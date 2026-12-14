import { useCallback, useEffect, useRef, useState } from 'react';
import {
  Ambulance as AmbulanceIcon,
  CloudOff,
  HeartPulse,
  Navigation,
  RefreshCw,
  Wifi,
} from 'lucide-react';
import { api, getStoredAuth, makeIdempotencyKey } from '../lib/api';
import {
  clearOfflineMutations,
  enqueueOfflineMutation,
  listOfflineMutations,
  type QueuedResponderMutation,
} from '../lib/offlineQueue';
import { connectRescueWebSocket } from '../lib/ws';
import { LiveMap } from '../components/LiveMap';
import type { Ambulance, HospitalView, RoadEdge, RoadNode, SosIncident, TrafficSignal } from '../types';

export function ResponderPage() {
  const [unitId, setUnitId] = useState(1);
  const [ambulances, setAmbulances] = useState<Ambulance[]>([]);
  const [incidents, setIncidents] = useState<SosIncident[]>([]);
  const [nodes, setNodes] = useState<RoadNode[]>([]);
  const [edges, setEdges] = useState<RoadEdge[]>([]);
  const [hospitals, setHospitals] = useState<HospitalView[]>([]);
  const [signals, setSignals] = useState<TrafficSignal[]>([]);

  const [streamingGps, setStreamingGps] = useState(false);
  const [routeDriverActive, setRouteDriverActive] = useState(false);
  const [offlineMode, setOfflineMode] = useState(false);
  const [queued, setQueued] = useState<QueuedResponderMutation[]>([]);
  const [clientSeq, setClientSeq] = useState(() => Date.now());
  const [lastTcpInfo, setLastTcpInfo] = useState<string>('Idle');
  const [notice, setNotice] = useState<string | null>(null);

  const [vitals, setVitals] = useState({
    spo2: 96,
    bloodPressure: '118/76',
    heartRate: 92,
    gcsScore: 15,
    allergies: 'None known',
    interventions: '12-lead ECG, IV access, O2 4L/min',
    notes: 'Alert and oriented, en route',
  });

  const watchIdRef = useRef<number | null>(null);
  const routeStepRef = useRef(0);

  const refreshState = useCallback(async () => {
    try {
      const [graph, state, q] = await Promise.all([
        api.getMapGraph(),
        api.getDispatchState(),
        listOfflineMutations(),
      ]);
      setNodes(graph.nodes);
      setEdges(graph.edges);
      setHospitals(state.hospitals);
      setAmbulances(state.ambulances);
      setSignals(state.signals);
      setIncidents(state.incidents);
      setQueued(q);
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Unable to fetch state');
    }
  }, []);

  useEffect(() => {
    void refreshState();
    const disconnect = connectRescueWebSocket(['/topic/telemetry', '/topic/dispatch'], () => {
      void refreshState();
    });
    return disconnect;
  }, [refreshState]);

  async function ensureParamedicAuth() {
    const auth = getStoredAuth();
    if (!auth) {
      await api.login(unitId === 2 ? 'paramedic2' : 'paramedic1', 'RescueMedic2026!');
    }
  }

  const activeUnit = ambulances.find((a) => a.id === unitId) ?? ambulances[0];
  const assignedIncident = incidents.find((i) => i.assignedAmbulanceId === unitId) ?? incidents[0];

  // Real browser/phone GPS transmitter -> TCP :9090 bridge
  useEffect(() => {
    if (!streamingGps) {
      if (watchIdRef.current !== null && navigator.geolocation) {
        navigator.geolocation.clearWatch(watchIdRef.current);
        watchIdRef.current = null;
      }
      return;
    }
    if (!navigator.geolocation) {
      setNotice('Geolocation not supported in this browser');
      setStreamingGps(false);
      return;
    }

    let cancelled = false;
    void ensureParamedicAuth();

    watchIdRef.current = navigator.geolocation.watchPosition(
      async (pos) => {
        if (cancelled) return;
        const speedKmh = pos.coords.speed ? Math.max(0, pos.coords.speed * 3.6) : 42.0;
        try {
          const res = await api.bridgeTcpFrame({
            ambulanceId: unitId,
            lat: pos.coords.latitude,
            lng: pos.coords.longitude,
            speedKmh,
            flags: 3,
          });
          setLastTcpInfo(
            `TCP:${res.tcpPort} ${res.bytesSent}B · seq=${res.seqNo} · epoch=${res.epoch} (${res.accepted ? 'ACK' : 'NACK'})`
          );
        } catch (err) {
          setLastTcpInfo(err instanceof Error ? err.message : 'TCP relay error');
        }
      },
      (err) => setNotice(`GPS Watch Error: ${err.message}`),
      { enableHighAccuracy: true, maximumAge: 1000, timeout: 10000 }
    );

    return () => {
      cancelled = true;
      if (watchIdRef.current !== null && navigator.geolocation) {
        navigator.geolocation.clearWatch(watchIdRef.current);
        watchIdRef.current = null;
      }
    };
  }, [streamingGps, unitId]);

  // Optional real-road polyline driver (uses actual road_edges / A* route waypoints when indoors)
  useEffect(() => {
    if (!routeDriverActive) return;
    let active = true;

    const waypoints =
      assignedIncident?.route && assignedIncident.route.length >= 2
        ? assignedIncident.route.map((p) => ({ lat: p.lat, lng: p.lng }))
        : nodes.slice(0, 12).map((n) => ({ lat: n.lat, lng: n.lng }));

    if (waypoints.length === 0) {
      setRouteDriverActive(false);
      return;
    }

    const timer = window.setInterval(async () => {
      if (!active) return;
      const wp = waypoints[routeStepRef.current % waypoints.length];
      routeStepRef.current += 1;
      try {
        await ensureParamedicAuth();
        const res = await api.bridgeTcpFrame({
          ambulanceId: unitId,
          lat: wp.lat,
          lng: wp.lng,
          speedKmh: 54.0,
          flags: 5,
        });
        setLastTcpInfo(
          `Road-Driver TCP:${res.tcpPort} ${res.bytesSent}B · seq=${res.seqNo} (${res.accepted ? 'ACK' : 'NACK'})`
        );
      } catch (err) {
        setLastTcpInfo(err instanceof Error ? err.message : 'TCP relay failed');
      }
    }, 1200);

    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [routeDriverActive, unitId, assignedIncident?.id, nodes.length]);

  async function handleStageUpdate(stage: string) {
    if (!assignedIncident) {
      setNotice('No active incident to update');
      return;
    }
    const seq = clientSeq + 1;
    setClientSeq(seq);
    const idempotencyKey = makeIdempotencyKey(`resp-${unitId}-${seq}`);

    if (offlineMode) {
      await enqueueOfflineMutation({
        idempotencyKey,
        ambulanceId: unitId,
        clientSeq: seq,
        mutationType: 'STATUS_UPDATE',
        payload: { incidentId: assignedIncident.id, status: stage },
      });
      setQueued(await listOfflineMutations());
      setNotice(`Queued stage ${stage} in IndexedDB (seq=${seq})`);
      return;
    }

    try {
      await ensureParamedicAuth();
      await api.updateResponderStatus({
        ambulanceId: unitId,
        incidentId: assignedIncident.id,
        status: stage,
        idempotencyKey,
        clientSeq: seq,
      });
      setNotice(`Stage updated -> ${stage}`);
      await refreshState();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Stage update failed');
    }
  }

  async function handleSubmitHandoff(e: React.FormEvent) {
    e.preventDefault();
    if (!assignedIncident) {
      setNotice('No active incident for handoff');
      return;
    }
    const hospId = assignedIncident.assignedHospitalId || hospitals[0]?.id || 1;
    const seq = clientSeq + 1;
    setClientSeq(seq);
    const idempotencyKey = makeIdempotencyKey(`handoff-${unitId}-${seq}`);

    if (offlineMode) {
      await enqueueOfflineMutation({
        idempotencyKey,
        ambulanceId: unitId,
        clientSeq: seq,
        mutationType: 'HANDOFF_PACKET',
        payload: {
          incidentId: assignedIncident.id,
          hospitalId: hospId,
          ...vitals,
        },
      });
      setQueued(await listOfflineMutations());
      setNotice(`Queued vitals handoff packet in IndexedDB (seq=${seq})`);
      return;
    }

    try {
      await ensureParamedicAuth();
      await api.submitHandoff({
        incidentId: assignedIncident.id,
        ambulanceId: unitId,
        hospitalId: hospId,
        ...vitals,
      });
      setNotice('Pre-arrival vitals handoff pushed live to /hospital');
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Handoff failed');
    }
  }

  async function handleReconcileOffline() {
    const items = await listOfflineMutations();
    if (items.length === 0) {
      setNotice('IndexedDB offline queue is empty');
      return;
    }
    try {
      await ensureParamedicAuth();
      const res = await api.syncOfflineMutations(
        items.map((m) => ({
          idempotencyKey: m.idempotencyKey,
          ambulanceId: m.ambulanceId,
          clientSeq: m.clientSeq,
          mutationType: m.mutationType,
          payload: m.payload,
        }))
      );
      await clearOfflineMutations();
      setQueued([]);
      setOfflineMode(false);
      setNotice(`Reconciled ${res.applied} offline mutation(s), deduplicated ${res.deduplicated}`);
      await refreshState();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Offline sync failed');
    }
  }

  return (
    <div className="mx-auto max-w-[1400px] space-y-4 px-4 py-4 pb-24 md:pb-8">
      {/* Responder Control Header */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-800 bg-slate-950/90 p-4">
        <div className="flex flex-wrap items-center gap-3">
          <div className="flex items-center gap-2 text-sm font-bold text-white">
            <AmbulanceIcon className="h-5 w-5 text-[#00E5FF]" />
            <span>Paramedic Mobile Console</span>
          </div>
          <select
            value={unitId}
            onChange={(e) => setUnitId(Number(e.target.value))}
            className="rounded-lg border border-slate-700 bg-[#090D16] px-3 py-1.5 text-xs font-semibold text-white"
          >
            {ambulances.map((a) => (
              <option key={a.id} value={a.id}>
                {a.callSign} ({a.capability}) · {a.status}
              </option>
            ))}
          </select>
          <span className="font-mono text-xs text-slate-400">{lastTcpInfo}</span>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => setStreamingGps((v) => !v)}
            className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold ${
              streamingGps
                ? 'bg-[#10B981] text-slate-950'
                : 'border border-cyan-500/40 bg-cyan-500/10 text-[#00E5FF]'
            }`}
          >
            <Navigation className="h-3.5 w-3.5" />
            {streamingGps ? 'Streaming Live Device GPS' : 'Stream Device GPS -> TCP:9090'}
          </button>

          <button
            type="button"
            onClick={() => setRouteDriverActive((v) => !v)}
            className={`rounded-lg px-3 py-1.5 text-xs font-semibold ${
              routeDriverActive
                ? 'bg-[#00E5FF] text-slate-950'
                : 'border border-slate-700 bg-slate-900 text-slate-200'
            }`}
          >
            {routeDriverActive ? 'Stop Road-Polyline Driver' : 'Drive Real Road Polyline (Indoor Test)'}
          </button>

          <button
            type="button"
            onClick={() => setOfflineMode((v) => !v)}
            className={`inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold ${
              offlineMode
                ? 'bg-[#F59E0B] text-slate-950'
                : 'border border-slate-700 bg-slate-900 text-slate-200'
            }`}
          >
            {offlineMode ? <CloudOff className="h-3.5 w-3.5" /> : <Wifi className="h-3.5 w-3.5" />}
            {offlineMode ? `Offline Mode (${queued.length} queued)` : 'Online Mode'}
          </button>

          {queued.length > 0 && (
            <button
              type="button"
              onClick={() => void handleReconcileOffline()}
              className="inline-flex items-center gap-1.5 rounded-lg bg-[#10B981] px-3 py-1.5 text-xs font-bold text-slate-950"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              Sync {queued.length} IndexedDB Item(s)
            </button>
          )}
        </div>
      </div>

      {notice && (
        <div className="rounded-lg border border-cyan-500/30 bg-cyan-950/30 px-3.5 py-2 text-xs text-cyan-200">
          {notice}
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        {/* Stage Controls + Vitals Handoff Form */}
        <div className="space-y-4 lg:col-span-5">
          <div className="rounded-xl border border-slate-800 bg-slate-950/90 p-4">
            <h2 className="text-sm font-bold text-white">Active Assignment Stage</h2>
            {assignedIncident ? (
              <div className="mt-2 space-y-2 text-xs">
                <div className="flex items-center justify-between">
                  <span className="font-mono font-bold text-[#F43F5E]">
                    {assignedIncident.trackingCode} · {assignedIncident.severity}
                  </span>
                  <span className="rounded bg-cyan-500/15 px-2 py-0.5 font-mono text-[#00E5FF]">
                    {assignedIncident.status}
                  </span>
                </div>
                <div className="text-slate-300">
                  Location: {assignedIncident.locationLabel || `${assignedIncident.lat.toFixed(4)}, ${assignedIncident.lng.toFixed(4)}`}
                </div>
                <div className="grid grid-cols-2 gap-2 pt-1 sm:grid-cols-4">
                  {['DISPATCHED', 'ON_SCENE', 'TRANSPORTING', 'ARRIVED'].map((stage) => (
                    <button
                      key={stage}
                      type="button"
                      onClick={() => void handleStageUpdate(stage)}
                      className="rounded-lg border border-slate-700 bg-[#090D16] py-2 text-[11px] font-semibold text-slate-200 hover:border-cyan-400 hover:text-[#00E5FF]"
                    >
                      {stage}
                    </button>
                  ))}
                </div>
              </div>
            ) : (
              <p className="mt-2 text-xs text-slate-400">
                No active incident assigned. Submit an SOS on /sos to assign a unit.
              </p>
            )}
          </div>

          <form
            onSubmit={(e) => void handleSubmitHandoff(e)}
            className="space-y-3 rounded-xl border border-slate-800 bg-slate-950/90 p-4"
          >
            <h2 className="flex items-center gap-2 text-sm font-bold text-white">
              <HeartPulse className="h-4 w-4 text-[#F43F5E]" />
              Pre-Arrival Hospital Handoff Packet
            </h2>
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">SpO2 (%)</label>
                <input
                  type="number"
                  value={vitals.spo2}
                  onChange={(e) => setVitals({ ...vitals, spo2: Number(e.target.value) })}
                  className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-2.5 py-1.5 text-xs text-white"
                />
              </div>
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">BP (mmHg)</label>
                <input
                  value={vitals.bloodPressure}
                  onChange={(e) => setVitals({ ...vitals, bloodPressure: e.target.value })}
                  className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-2.5 py-1.5 text-xs text-white"
                />
              </div>
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">HR (bpm)</label>
                <input
                  type="number"
                  value={vitals.heartRate}
                  onChange={(e) => setVitals({ ...vitals, heartRate: Number(e.target.value) })}
                  className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-2.5 py-1.5 text-xs text-white"
                />
              </div>
              <div>
                <label className="mb-1 block text-[11px] text-slate-400">GCS (3-15)</label>
                <input
                  type="number"
                  value={vitals.gcsScore}
                  onChange={(e) => setVitals({ ...vitals, gcsScore: Number(e.target.value) })}
                  className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-2.5 py-1.5 text-xs text-white"
                />
              </div>
            </div>
            <div>
              <label className="mb-1 block text-[11px] text-slate-400">Allergies</label>
              <input
                value={vitals.allergies}
                onChange={(e) => setVitals({ ...vitals, allergies: e.target.value })}
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-2.5 py-1.5 text-xs text-white"
              />
            </div>
            <div>
              <label className="mb-1 block text-[11px] text-slate-400">Interventions</label>
              <input
                value={vitals.interventions}
                onChange={(e) => setVitals({ ...vitals, interventions: e.target.value })}
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-2.5 py-1.5 text-xs text-white"
              />
            </div>
            <button
              type="submit"
              className="w-full rounded-lg bg-[#00E5FF] py-2 text-xs font-bold text-slate-950 hover:bg-cyan-300"
            >
              {offlineMode ? 'Queue Vitals in IndexedDB' : 'Transmit Pre-Arrival Handoff to ER'}
            </button>
          </form>
        </div>

        <div className="lg:col-span-7">
          <LiveMap
            nodes={nodes}
            edges={edges}
            hospitals={hospitals}
            ambulances={ambulances}
            signals={signals}
            incidents={assignedIncident ? [assignedIncident] : incidents}
            center={activeUnit ? [activeUnit.lat, activeUnit.lng] : [37.7735, -122.419]}
            heightClass="h-[440px] lg:h-[580px]"
          />
        </div>
      </div>
    </div>
  );
}
