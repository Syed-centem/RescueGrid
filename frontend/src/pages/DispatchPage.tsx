import { useCallback, useEffect, useState } from 'react';
import {
  AlertTriangle,
  Flame,
  Globe,
  GitBranch,
  LocateFixed,
  ShieldAlert,
  Zap,
} from 'lucide-react';
import { API_BASE_URL, api, getStoredAuth, makeIdempotencyKey } from '../lib/api';
import { connectRescueWebSocket } from '../lib/ws';
import { LiveMap } from '../components/LiveMap';
import { InternalsDrawer } from '../components/InternalsDrawer';
import type {
  Ambulance,
  HeapPriorityItem,
  HospitalView,
  RoadEdge,
  RoadNode,
  RouteComparison,
  SosIncident,
  TrafficSignal,
} from '../types';

const CITY_PRESETS = [
  { label: 'San Francisco', minLat: 37.752, minLng: -122.435, maxLat: 37.788, maxLng: -122.395 },
  { label: 'NYC Midtown', minLat: 40.742, minLng: -73.998, maxLat: 40.768, maxLng: -73.968 },
  { label: 'Chicago Loop', minLat: 41.872, minLng: -87.642, maxLat: 41.894, maxLng: -87.614 },
  { label: 'London Central', minLat: 51.501, minLng: -0.145, maxLat: 51.522, maxLng: -0.105 },
  { label: 'Bengaluru Central', minLat: 12.955, minLng: 77.585, maxLat: 12.985, maxLng: 77.625 },
];

export function DispatchPage() {
  const [nodes, setNodes] = useState<RoadNode[]>([]);
  const [edges, setEdges] = useState<RoadEdge[]>([]);
  const [hospitals, setHospitals] = useState<HospitalView[]>([]);
  const [ambulances, setAmbulances] = useState<Ambulance[]>([]);
  const [signals, setSignals] = useState<TrafficSignal[]>([]);
  const [incidents, setIncidents] = useState<SosIncident[]>([]);
  const [heapOrder, setHeapOrder] = useState<HeapPriorityItem[]>([]);
  const [graphSource, setGraphSource] = useState('SEEDED_REAL_OSM');
  const [center, setCenter] = useState<[number, number]>([37.7735, -122.419]);
  const [comparison, setComparison] = useState<RouteComparison | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [loadingRegion, setLoadingRegion] = useState(false);

  const [bbox, setBbox] = useState({
    minLat: '37.752',
    minLng: '-122.435',
    maxLat: '37.788',
    maxLng: '-122.395',
  });

  const [stressState, setStressState] = useState<{
    running: boolean;
    summary: string | null;
  }>({ running: false, summary: null });

  const refreshAll = useCallback(async () => {
    try {
      const [graph, state] = await Promise.all([api.getMapGraph(), api.getDispatchState()]);
      setNodes(graph.nodes);
      setEdges(graph.edges);
      setGraphSource(graph.source);
      setHospitals(state.hospitals);
      setAmbulances(state.ambulances);
      setSignals(state.signals);
      setIncidents(state.incidents);
      setHeapOrder(state.heapOrder);
      if (graph.nodes.length > 0) {
        const mid = graph.nodes[Math.floor(graph.nodes.length / 2)];
        setCenter([mid.lat, mid.lng]);
      }
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Failed to load dispatch state');
    }
  }, []);

  useEffect(() => {
    void refreshAll();
    const disconnect = connectRescueWebSocket(
      ['/topic/telemetry', '/topic/dispatch', '/topic/hospital', '/topic/map'],
      (ev) => {
        if (ev.eventType === 'GPS_DELTA') {
          const p = ev.payload as {
            ambulanceId: number;
            lat: number;
            lng: number;
            speedKmh: number;
            seqNo: number;
            epoch: number;
            etaSeconds: number;
          };
          setAmbulances((prev) =>
            prev.map((a) =>
              a.id === p.ambulanceId
                ? { ...a, lat: p.lat, lng: p.lng, speedKmh: p.speedKmh, lastSeqNo: p.seqNo, fencingEpoch: p.epoch }
                : a
            )
          );
          if (p.etaSeconds > 0) {
            setIncidents((prev) =>
              prev.map((i) => (i.assignedAmbulanceId === p.ambulanceId ? { ...i, etaSeconds: p.etaSeconds } : i))
            );
          }
        } else {
          void refreshAll();
        }
      }
    );
    return disconnect;
  }, [refreshAll]);

  async function ensureDispatcherAuth() {
    const cur = getStoredAuth();
    if (!cur || (cur.role !== 'DISPATCHER' && cur.role !== 'SYSTEM_ADMIN')) {
      await api.login('dispatcher', 'RescueDispatch2026!');
    }
  }

  async function handleLoadOverpass(minLat: number, minLng: number, maxLat: number, maxLng: number) {
    setLoadingRegion(true);
    setNotice(null);
    try {
      await ensureDispatcherAuth();
      const res = await api.loadOverpassRegion(minLat, minLng, maxLat, maxLng);
      setNotice(
        res.circuitBreakerFallback
          ? `Circuit Breaker fallback active — loaded ${res.nodesLoaded} cached nodes (${res.source})`
          : `Loaded ${res.nodesLoaded} nodes & ${res.edgesLoaded} edges from ${res.source}`
      );
      await refreshAll();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Region import failed');
    } finally {
      setLoadingRegion(false);
    }
  }

  function handleLoadAroundMyLocation() {
    if (!navigator.geolocation) {
      setNotice('Geolocation unavailable in this browser');
      return;
    }
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        const lat = pos.coords.latitude;
        const lng = pos.coords.longitude;
        const minLat = +(lat - 0.014).toFixed(4);
        const maxLat = +(lat + 0.014).toFixed(4);
        const minLng = +(lng - 0.016).toFixed(4);
        const maxLng = +(lng + 0.016).toFixed(4);
        setBbox({
          minLat: String(minLat),
          minLng: String(minLng),
          maxLat: String(maxLat),
          maxLng: String(maxLng),
        });
        setCenter([lat, lng]);
        void handleLoadOverpass(minLat, minLng, maxLat, maxLng);
      },
      (err) => setNotice(`GPS denied/unavailable: ${err.message}`),
      { enableHighAccuracy: true, timeout: 8000 }
    );
  }

  async function handleToggleEdgeBlock(edge: RoadEdge) {
    try {
      await ensureDispatcherAuth();
      const res = await api.toggleRoadBlock(edge.id, !edge.blocked);
      setNotice(
        `${edge.streetName} ${res.blocked ? 'BLOCKED' : 'REOPENED'} · Rerouted ${res.reroutedIncidents} active incident(s)`
      );
      await refreshAll();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Failed to toggle road block');
    }
  }

  async function handleCompareRoutes(incidentId: number) {
    try {
      await ensureDispatcherAuth();
      const cmp = await api.compareRoutes(incidentId);
      setComparison(cmp);
      setNotice(
        `A*: ${cmp.astar.exploredNodesCount} nodes (${cmp.astar.runtimeMicros} µs) vs Dijkstra: ${cmp.dijkstra.exploredNodesCount} nodes (${cmp.dijkstra.runtimeMicros} µs)`
      );
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Route comparison failed');
    }
  }

  async function handleUpgradeSeverity(incidentId: number, severity: string) {
    try {
      await ensureDispatcherAuth();
      await api.upgradeIncidentSeverity(incidentId, severity);
      setNotice(`Incident #${incidentId} upgraded to ${severity} (Heap O(log N) + Green Corridor)`);
      await refreshAll();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Upgrade failed');
    }
  }

  async function handleFenceUnit(ambulanceId: number) {
    try {
      await ensureDispatcherAuth();
      const res = await api.fenceAndRedispatchUnit(ambulanceId);
      setNotice(`Unit #${ambulanceId} fenced at epoch #${res.newEpoch}; incident re-dispatched`);
      await refreshAll();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Fence failed');
    }
  }

  /**
   * Fires 200 genuine parallel HTTP + TCP :9090 bridge requests against the live backend:
   * - 100 TCP binary frame relays (RingBuffer pressure + coalescing + NIO Selector)
   * - 60 concurrent bed reservations on Hospital 4 (SELECT ... FOR UPDATE isolation)
   * - 40 SOS submissions (TokenBucketRateLimiter + Bloom Filter + QuadTree + A*)
   */
  async function handleRun200StressTest() {
    setStressState({ running: true, summary: null });
    const t0 = performance.now();
    try {
      await ensureDispatcherAuth();
      const auth = getStoredAuth();
      const headers: Record<string, string> = {
        'Content-Type': 'application/json',
        ...(auth?.token ? { Authorization: `Bearer ${auth.token}` } : {}),
      };

      const tasks: Array<Promise<{ kind: string; status: number }>> = [];

      // 100 TCP :9090 binary GPS relays
      for (let i = 0; i < 100; i++) {
        const unitId = (i % 6) + 1;
        tasks.push(
          fetch(`${API_BASE_URL}/api/telemetry/bridge-frame`, {
            method: 'POST',
            headers,
            body: JSON.stringify({
              ambulanceId: unitId,
              lat: center[0] + (Math.random() - 0.5) * 0.01,
              lng: center[1] + (Math.random() - 0.5) * 0.01,
              speedKmh: 58.0,
              flags: 1,
            }),
          }).then((r) => ({ kind: 'tcp', status: r.status }))
        );
      }

      // 60 concurrent bed reservation races on Hospital 4
      for (let i = 0; i < 60; i++) {
        tasks.push(
          fetch(`${API_BASE_URL}/api/hospitals/4/beds/reserve`, {
            method: 'POST',
            headers,
            body: JSON.stringify({ bedType: 'ICU', incidentId: 9000 + i }),
          }).then((r) => ({ kind: 'bed', status: r.status }))
        );
      }

      // 40 concurrent SOS calls
      for (let i = 0; i < 40; i++) {
        tasks.push(
          fetch(`${API_BASE_URL}/api/sos`, {
            method: 'POST',
            headers: {
              'Content-Type': 'application/json',
              'Idempotency-Key': makeIdempotencyKey(`stress-${i}`),
            },
            body: JSON.stringify({
              callerName: `Stress Caller ${i}`,
              callerPhone: `415-555-${String(1000 + (i % 8)).padStart(4, '0')}`,
              lat: center[0] + (Math.random() - 0.5) * 0.015,
              lng: center[1] + (Math.random() - 0.5) * 0.015,
              locationLabel: 'Stress Test Corridor',
              severity: i % 3 === 0 ? 'CRITICAL_CARDIAC' : 'TRAUMA',
              requiredCapability: i % 3 === 0 ? 'CARDIAC' : 'ALS',
            }),
          }).then((r) => ({ kind: 'sos', status: r.status }))
        );
      }

      const results = await Promise.all(tasks);
      const elapsedMs = Math.round(performance.now() - t0);

      const tcpOk = results.filter((r) => r.kind === 'tcp' && r.status === 200).length;
      const bedWins = results.filter((r) => r.kind === 'bed' && r.status === 200).length;
      const bedConflicts = results.filter((r) => r.kind === 'bed' && r.status === 409).length;
      const sosOk = results.filter((r) => r.kind === 'sos' && (r.status === 201 || r.status === 200)).length;
      const sosLimited = results.filter((r) => r.kind === 'sos' && r.status === 429).length;

      setStressState({
        running: false,
        summary: `200 real requests in ${elapsedMs}ms · TCP:9090 OK=${tcpOk}/100 · Bed SELECT FOR UPDATE wins=${bedWins}, conflicts(409)=${bedConflicts} · SOS created=${sosOk}, rate-limited(429)=${sosLimited}`,
      });
      await refreshAll();
    } catch (err) {
      setStressState({
        running: false,
        summary: err instanceof Error ? err.message : 'Stress test failed',
      });
    }
  }

  return (
    <div className="mx-auto max-w-[1600px] space-y-4 px-4 py-4 pb-24 md:pb-8">
      {/* Action & Overpass Region Toolbar */}
      <div className="flex flex-col gap-3 rounded-xl border border-slate-800 bg-slate-950/90 p-3.5 lg:flex-row lg:items-center lg:justify-between">
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex items-center gap-1.5 rounded-md border border-cyan-500/30 bg-cyan-500/10 px-2.5 py-1 text-xs font-semibold text-[#00E5FF]">
            <Globe className="h-3.5 w-3.5" />
            Graph: {graphSource} ({nodes.length} nodes / {edges.length} edges)
          </span>
          {CITY_PRESETS.map((p) => (
            <button
              key={p.label}
              type="button"
              disabled={loadingRegion}
              onClick={() => {
                setBbox({
                  minLat: String(p.minLat),
                  minLng: String(p.minLng),
                  maxLat: String(p.maxLat),
                  maxLng: String(p.maxLng),
                });
                void handleLoadOverpass(p.minLat, p.minLng, p.maxLat, p.maxLng);
              }}
              className="rounded-md border border-slate-700 bg-slate-900 px-2.5 py-1 text-xs font-medium text-slate-200 hover:border-cyan-400 hover:text-[#00E5FF] disabled:opacity-50"
            >
              {p.label}
            </button>
          ))}
          <button
            type="button"
            disabled={loadingRegion}
            onClick={handleLoadAroundMyLocation}
            className="inline-flex items-center gap-1 rounded-md border border-emerald-500/40 bg-emerald-500/10 px-2.5 py-1 text-xs font-semibold text-[#10B981] hover:bg-emerald-500/20 disabled:opacity-50"
          >
            <LocateFixed className="h-3.5 w-3.5" />
            Load My Real GPS City
          </button>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={loadingRegion}
            onClick={() =>
              void handleLoadOverpass(
                parseFloat(bbox.minLat),
                parseFloat(bbox.minLng),
                parseFloat(bbox.maxLat),
                parseFloat(bbox.maxLng)
              )
            }
            className="rounded-lg border border-cyan-500/40 bg-cyan-500/15 px-3 py-1.5 text-xs font-semibold text-[#00E5FF] hover:bg-cyan-500/25 disabled:opacity-50"
          >
            {loadingRegion ? 'Importing OSM...' : 'Load Real City Area (Overpass)'}
          </button>

          <button
            type="button"
            disabled={stressState.running}
            onClick={() => void handleRun200StressTest()}
            className="inline-flex items-center gap-1.5 rounded-lg bg-[#F43F5E] px-3 py-1.5 text-xs font-bold text-white hover:bg-rose-600 disabled:opacity-50"
          >
            <Flame className="h-3.5 w-3.5" />
            {stressState.running ? 'Firing 200 Requests...' : 'Run Real 200-Request Concurrent Stress Test'}
          </button>
        </div>
      </div>

      {notice && (
        <div className="rounded-lg border border-cyan-500/30 bg-cyan-950/30 px-3.5 py-2 text-xs text-cyan-200">
          {notice}
        </div>
      )}
      {stressState.summary && (
        <div className="rounded-lg border border-amber-500/40 bg-amber-950/30 px-3.5 py-2 font-mono text-xs text-[#F59E0B]">
          {stressState.summary}
        </div>
      )}

      {/* Main Tactical Grid: Map + Priority Queue / Fleet */}
      <div className="grid grid-cols-1 gap-4 xl:grid-cols-12">
        <div className="space-y-3 xl:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-400">
            <span>Click any road segment on the map to toggle a live traffic blockage and trigger A* rerouting.</span>
            {comparison && (
              <button
                type="button"
                onClick={() => setComparison(null)}
                className="text-[#00E5FF] underline"
              >
                Clear A* / Dijkstra Overlay
              </button>
            )}
          </div>
          <LiveMap
            nodes={nodes}
            edges={edges}
            hospitals={hospitals}
            ambulances={ambulances}
            signals={signals}
            incidents={incidents}
            center={center}
            comparison={comparison}
            onToggleEdgeBlock={handleToggleEdgeBlock}
          />
          {comparison && (
            <div className="grid grid-cols-1 gap-3 rounded-xl border border-slate-800 bg-slate-950/90 p-3 sm:grid-cols-2">
              <div className="rounded-lg border border-emerald-500/30 bg-emerald-500/5 p-3">
                <div className="text-xs font-bold text-[#10B981]">A* (Haversine Heuristic)</div>
                <div className="mt-1 font-mono text-xs text-slate-200">
                  Explored: {comparison.astar.exploredNodesCount} nodes · Runtime: {comparison.astar.runtimeMicros} µs ·{' '}
                  {Math.round(comparison.astar.distanceMeters)} m
                </div>
              </div>
              <div className="rounded-lg border border-amber-500/30 bg-amber-500/5 p-3">
                <div className="text-xs font-bold text-[#F59E0B]">Dijkstra Baseline</div>
                <div className="mt-1 font-mono text-xs text-slate-200">
                  Explored: {comparison.dijkstra.exploredNodesCount} nodes · Runtime: {comparison.dijkstra.runtimeMicros} µs ·{' '}
                  {Math.round(comparison.dijkstra.distanceMeters)} m
                </div>
              </div>
            </div>
          )}
        </div>

        {/* Right Side: Priority Dispatch Heap + Fleet Status */}
        <div className="space-y-4 xl:col-span-4">
          <div className="rounded-xl border border-slate-800 bg-slate-950/90 p-4">
            <div className="mb-3 flex items-center justify-between">
              <h2 className="flex items-center gap-2 text-sm font-bold text-white">
                <ShieldAlert className="h-4 w-4 text-[#F43F5E]" />
                Priority Incident Queue (Max-Heap)
              </h2>
              <span className="font-mono text-xs text-slate-400">{incidents.length} active</span>
            </div>

            {incidents.length === 0 ? (
              <p className="text-xs text-slate-400">
                No active emergencies. Submit one on <span className="text-[#00E5FF]">/sos</span> or run the stress test.
              </p>
            ) : (
              <div className="space-y-2.5">
                {incidents.map((inc) => {
                  const heapScore = heapOrder.find((h) => h.incidentId === inc.id)?.priorityScore;
                  return (
                    <div
                      key={inc.id}
                      className="rounded-lg border border-slate-800 bg-[#090D16] p-3 text-xs"
                    >
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-mono font-bold text-[#F43F5E]">
                          {inc.trackingCode} · {inc.severity}
                        </span>
                        <span className="rounded bg-cyan-500/15 px-1.5 py-0.5 font-mono text-[11px] text-[#00E5FF]">
                          {inc.status} · ETA {inc.etaSeconds ?? '--'}s
                        </span>
                      </div>
                      <div className="mt-1 text-slate-300">
                        {inc.callerName} ({inc.maskedPhone}) · {inc.locationLabel || `${inc.lat.toFixed(4)}, ${inc.lng.toFixed(4)}`}
                      </div>
                      {inc.probableDuplicate && (
                        <div className="mt-1 inline-flex items-center gap-1 text-[11px] text-[#F59E0B]">
                          <AlertTriangle className="h-3 w-3" /> Bloom Filter flagged probable duplicate
                        </div>
                      )}
                      <div className="mt-2 flex flex-wrap items-center gap-1.5">
                        <button
                          type="button"
                          onClick={() => void handleCompareRoutes(inc.id)}
                          className="inline-flex items-center gap-1 rounded border border-slate-700 bg-slate-900 px-2 py-1 text-[11px] text-slate-200 hover:border-cyan-400"
                        >
                          <GitBranch className="h-3 w-3 text-[#00E5FF]" />
                          A* vs Dijkstra
                        </button>
                        {inc.severity !== 'CRITICAL_CARDIAC' && (
                          <button
                            type="button"
                            onClick={() => void handleUpgradeSeverity(inc.id, 'CRITICAL_CARDIAC')}
                            className="inline-flex items-center gap-1 rounded border border-rose-500/40 bg-rose-500/10 px-2 py-1 text-[11px] text-[#F43F5E] hover:bg-rose-500/20"
                          >
                            <Zap className="h-3 w-3" />
                            Upgrade Cardiac + Green Wave
                          </button>
                        )}
                        {heapScore && (
                          <span className="ml-auto font-mono text-[10px] text-slate-500">
                            Score {Math.round(heapScore)}
                          </span>
                        )}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          <div className="rounded-xl border border-slate-800 bg-slate-950/90 p-4">
            <h2 className="mb-3 text-sm font-bold text-white">Live Fleet &amp; Fencing Epochs</h2>
            <div className="space-y-2">
              {ambulances.map((a) => (
                <div
                  key={a.id}
                  className="flex items-center justify-between gap-2 rounded-lg border border-slate-800 bg-[#090D16] px-3 py-2 text-xs"
                >
                  <div>
                    <div className="font-semibold text-white">
                      {a.callSign}{' '}
                      <span className="font-mono text-[10px] text-[#00E5FF]">[{a.capability}]</span>
                    </div>
                    <div className="font-mono text-[11px] text-slate-400">
                      Epoch #{a.fencingEpoch} · Seq {a.lastSeqNo} · {a.speedKmh.toFixed(0)} km/h
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    <span
                      className={`rounded px-2 py-0.5 font-mono text-[11px] font-semibold ${
                        a.status === 'AVAILABLE'
                          ? 'bg-emerald-500/15 text-[#10B981]'
                          : a.status === 'OFFLINE'
                            ? 'bg-rose-500/15 text-[#F43F5E]'
                            : 'bg-cyan-500/15 text-[#00E5FF]'
                      }`}
                    >
                      {a.status}
                    </span>
                    {a.assignedIncidentId && (
                      <button
                        type="button"
                        onClick={() => void handleFenceUnit(a.id)}
                        title="Simulate 3 missed heartbeats -> fence epoch & auto-redispatch"
                        className="rounded border border-amber-500/40 bg-amber-500/10 px-2 py-0.5 text-[10px] text-[#F59E0B] hover:bg-amber-500/20"
                      >
                        Fence
                      </button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>
      </div>

      {/* Collapsible CS Internals & Telemetry Inspector */}
      <InternalsDrawer />
    </div>
  );
}
