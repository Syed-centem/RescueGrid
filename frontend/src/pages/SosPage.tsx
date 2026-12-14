import { useEffect, useState } from 'react';
import { AlertTriangle, LocateFixed, Search, ShieldAlert } from 'lucide-react';
import { api, makeIdempotencyKey } from '../lib/api';
import { connectRescueWebSocket } from '../lib/ws';
import { LiveMap } from '../components/LiveMap';
import type { Ambulance, HospitalView, RoadEdge, RoadNode, SosIncident, TrafficSignal } from '../types';

export function SosPage() {
  const [nodes, setNodes] = useState<RoadNode[]>([]);
  const [edges, setEdges] = useState<RoadEdge[]>([]);
  const [hospitals, setHospitals] = useState<HospitalView[]>([]);
  const [ambulances, setAmbulances] = useState<Ambulance[]>([]);
  const [signals, setSignals] = useState<TrafficSignal[]>([]);

  const [callerName, setCallerName] = useState('');
  const [callerPhone, setCallerPhone] = useState('');
  const [lat, setLat] = useState(37.7749);
  const [lng, setLng] = useState(-122.4194);
  const [locationLabel, setLocationLabel] = useState('Market St & Van Ness Ave');
  const [severity, setSeverity] = useState('CRITICAL_CARDIAC');
  const [requiredCapability, setRequiredCapability] = useState('CARDIAC');

  const [searchQuery, setSearchQuery] = useState('');
  const [suggestions, setSuggestions] = useState<
    Array<{ label: string; kind: string; lat: number; lng: number; editDistance: number }>
  >([]);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [trackedIncident, setTrackedIncident] = useState<SosIncident | null>(null);
  const [trackedAmb, setTrackedAmb] = useState<Ambulance | null>(null);

  useEffect(() => {
    void api.getMapGraph().then((g) => {
      setNodes(g.nodes);
      setEdges(g.edges);
      setHospitals(g.hospitals);
      setAmbulances(g.ambulances);
      setSignals(g.signals);
    });
  }, []);

  useEffect(() => {
    const q = searchQuery.trim();
    if (!q) {
      setSuggestions([]);
      return;
    }
    const timer = window.setTimeout(() => {
      void api.searchLocations(q).then(setSuggestions).catch(() => setSuggestions([]));
    }, 150);
    return () => window.clearTimeout(timer);
  }, [searchQuery]);

  useEffect(() => {
    if (!trackedIncident) return;
    const code = trackedIncident.trackingCode;
    const disconnect = connectRescueWebSocket(['/topic/telemetry', '/topic/dispatch'], () => {
      void api.trackSos(code).then((res) => {
        setTrackedIncident(res.incident);
        if (res.ambulance && 'id' in res.ambulance) {
          setTrackedAmb(res.ambulance as Ambulance);
        }
      });
    });
    return disconnect;
  }, [trackedIncident?.trackingCode]);

  function useLiveGps() {
    if (!navigator.geolocation) {
      setError('Geolocation is not supported by this browser');
      return;
    }
    navigator.geolocation.getCurrentPosition(
      (pos) => {
        setLat(pos.coords.latitude);
        setLng(pos.coords.longitude);
        setLocationLabel(`Device GPS (${pos.coords.latitude.toFixed(5)}, ${pos.coords.longitude.toFixed(5)})`);
        setError(null);
      },
      (err) => setError(`GPS error: ${err.message}`),
      { enableHighAccuracy: true, timeout: 8000 }
    );
  }

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setSubmitting(true);
    setError(null);
    try {
      const res = await api.submitSos(
        {
          callerName: callerName || 'Emergency Caller',
          callerPhone: callerPhone || '415-555-0199',
          lat,
          lng,
          locationLabel,
          severity,
          requiredCapability,
        },
        makeIdempotencyKey('sos-web')
      );
      setTrackedIncident(res.incident);
      if (res.incident.assignedAmbulanceId) {
        const track = await api.trackSos(res.incident.trackingCode);
        if (track.ambulance && 'id' in track.ambulance) {
          setTrackedAmb(track.ambulance as Ambulance);
        }
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'SOS submission failed');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="mx-auto max-w-[1400px] space-y-4 px-4 py-4 pb-24 md:pb-8">
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        <form
          onSubmit={(e) => void handleSubmit(e)}
          className="space-y-3.5 rounded-xl border border-slate-800 bg-slate-950/90 p-4 lg:col-span-5"
        >
          <div className="flex items-center justify-between">
            <h1 className="flex items-center gap-2 text-base font-bold text-white">
              <ShieldAlert className="h-5 w-5 text-[#F43F5E]" />
              Public Emergency SOS
            </h1>
            <button
              type="button"
              onClick={useLiveGps}
              className="inline-flex items-center gap-1.5 rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-2.5 py-1 text-xs font-semibold text-[#00E5FF] hover:bg-cyan-500/20"
            >
              <LocateFixed className="h-3.5 w-3.5" />
              Use Device GPS
            </button>
          </div>

          {/* Trie Typo-Tolerant Search */}
          <div className="relative">
            <label className="mb-1 block text-xs font-medium text-slate-300">
              Location Search (Trie + Damerau-Levenshtein)
            </label>
            <div className="relative">
              <Search className="pointer-events-none absolute top-2.5 left-2.5 h-4 w-4 text-slate-400" />
              <input
                value={searchQuery}
                onChange={(e) => setSearchQuery(e.target.value)}
                placeholder="Type street or hospital (even with typos, e.g. Mrket)..."
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] py-2 pr-3 pl-9 text-xs text-white focus:border-cyan-400 focus:outline-none"
              />
            </div>
            {suggestions.length > 0 && (
              <div className="mt-1 max-h-44 overflow-y-auto rounded-lg border border-slate-700 bg-slate-900">
                {suggestions.map((s) => (
                  <button
                    key={`${s.label}-${s.kind}`}
                    type="button"
                    onClick={() => {
                      setLat(s.lat);
                      setLng(s.lng);
                      setLocationLabel(s.label);
                      setSearchQuery('');
                      setSuggestions([]);
                    }}
                    className="flex w-full items-center justify-between px-3 py-2 text-left text-xs text-slate-200 hover:bg-slate-800"
                  >
                    <span>
                      {s.label} <span className="text-[10px] text-[#00E5FF]">[{s.kind}]</span>
                    </span>
                    <span className="font-mono text-[10px] text-slate-400">
                      {s.editDistance === 0 ? 'exact' : `edit=${s.editDistance}`}
                    </span>
                  </button>
                ))}
              </div>
            )}
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label className="mb-1 block text-xs font-medium text-slate-300">Caller Name</label>
              <input
                value={callerName}
                onChange={(e) => setCallerName(e.target.value)}
                placeholder="Jane Doe"
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-3 py-2 text-xs text-white focus:border-cyan-400 focus:outline-none"
              />
            </div>
            <div>
              <label className="mb-1 block text-xs font-medium text-slate-300">Callback Phone</label>
              <input
                value={callerPhone}
                onChange={(e) => setCallerPhone(e.target.value)}
                placeholder="415-555-0142"
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-3 py-2 text-xs text-white focus:border-cyan-400 focus:outline-none"
              />
            </div>
          </div>

          <div>
            <label className="mb-1 block text-xs font-medium text-slate-300">Selected Pin / Address</label>
            <input
              value={locationLabel}
              onChange={(e) => setLocationLabel(e.target.value)}
              className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-3 py-2 text-xs text-white focus:border-cyan-400 focus:outline-none"
            />
            <div className="mt-1 font-mono text-[11px] text-slate-400">
              Lat: {lat.toFixed(5)} · Lng: {lng.toFixed(5)} (or click map to move pin)
            </div>
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label className="mb-1 block text-xs font-medium text-slate-300">Emergency Severity</label>
              <select
                value={severity}
                onChange={(e) => {
                  const val = e.target.value;
                  setSeverity(val);
                  if (val === 'CRITICAL_CARDIAC') setRequiredCapability('CARDIAC');
                  else if (val === 'OBSTETRIC') setRequiredCapability('NEONATAL');
                  else if (val === 'STROKE' || val === 'TRAUMA') setRequiredCapability('ALS');
                  else setRequiredCapability('BLS');
                }}
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-3 py-2 text-xs text-white focus:border-cyan-400 focus:outline-none"
              >
                <option value="CRITICAL_CARDIAC">CRITICAL_CARDIAC</option>
                <option value="STROKE">STROKE</option>
                <option value="TRAUMA">TRAUMA</option>
                <option value="OBSTETRIC">OBSTETRIC</option>
                <option value="MODERATE">MODERATE</option>
              </select>
            </div>
            <div>
              <label className="mb-1 block text-xs font-medium text-slate-300">Required Capability</label>
              <select
                value={requiredCapability}
                onChange={(e) => setRequiredCapability(e.target.value)}
                className="w-full rounded-lg border border-slate-700 bg-[#090D16] px-3 py-2 text-xs text-white focus:border-cyan-400 focus:outline-none"
              >
                <option value="CARDIAC">CARDIAC</option>
                <option value="ALS">ALS</option>
                <option value="NEONATAL">NEONATAL</option>
                <option value="BLS">BLS</option>
              </select>
            </div>
          </div>

          {error && (
            <div className="rounded-lg border border-rose-500/30 bg-rose-500/10 px-3 py-2 text-xs text-[#F43F5E]">
              {error}
            </div>
          )}

          <button
            type="submit"
            disabled={submitting}
            className="w-full rounded-xl bg-[#F43F5E] py-3 text-sm font-bold text-white hover:bg-rose-600 disabled:opacity-50"
          >
            {submitting ? 'Dispatching Nearest Unit...' : 'SEND LIVE SOS DISPATCH'}
          </button>

          {trackedIncident && (
            <div className="space-y-1.5 rounded-xl border border-cyan-500/40 bg-cyan-950/20 p-3.5 text-xs">
              <div className="flex items-center justify-between">
                <span className="font-mono text-sm font-bold text-[#00E5FF]">
                  Tracking: {trackedIncident.trackingCode}
                </span>
                <span className="rounded bg-emerald-500/15 px-2 py-0.5 font-mono text-[11px] text-[#10B981]">
                  {trackedIncident.status}
                </span>
              </div>
              {trackedIncident.probableDuplicate && (
                <div className="flex items-center gap-1.5 rounded border border-amber-500/40 bg-amber-500/10 px-2.5 py-1.5 text-[#F59E0B]">
                  <AlertTriangle className="h-4 w-4 shrink-0" />
                  <span>
                    Duplicate Bloom Filter Notice: Another similar emergency was recently reported within 150m.
                  </span>
                </div>
              )}
              <div className="text-slate-200">
                Assigned Unit:{' '}
                <span className="font-semibold text-white">
                  {trackedAmb ? `${trackedAmb.callSign} (${trackedAmb.capability})` : `Unit #${trackedIncident.assignedAmbulanceId ?? 'Pending'}`}
                </span>
              </div>
              <div className="text-slate-300">
                Live ETA: <span className="font-mono font-bold text-[#00E5FF]">{trackedIncident.etaSeconds ?? '--'}s</span>
              </div>
            </div>
          )}
        </form>

        <div className="lg:col-span-7">
          <LiveMap
            nodes={nodes}
            edges={edges}
            hospitals={hospitals}
            ambulances={trackedAmb ? [trackedAmb] : ambulances}
            signals={signals}
            incidents={trackedIncident ? [trackedIncident] : []}
            center={[lat, lng]}
            pickedPoint={[lat, lng]}
            heightClass="h-[460px] lg:h-[620px]"
            onMapClick={(clickLat, clickLng) => {
              setLat(clickLat);
              setLng(clickLng);
              setLocationLabel(`Map Pin (${clickLat.toFixed(5)}, ${clickLng.toFixed(5)})`);
            }}
          />
        </div>
      </div>
    </div>
  );
}
