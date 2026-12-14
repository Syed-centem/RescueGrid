import { useCallback, useEffect, useState } from 'react';
import { Ambulance as AmbulanceIcon, BedDouble, Building2, HeartPulse } from 'lucide-react';
import { api, getStoredAuth } from '../lib/api';
import { connectRescueWebSocket } from '../lib/ws';
import type { Ambulance, HospitalView, PatientHandoffPacket, SosIncident } from '../types';

export function HospitalPage() {
  const [hospitals, setHospitals] = useState<HospitalView[]>([]);
  const [handoffs, setHandoffs] = useState<PatientHandoffPacket[]>([]);
  const [incidents, setIncidents] = useState<SosIncident[]>([]);
  const [ambulances, setAmbulances] = useState<Ambulance[]>([]);
  const [notice, setNotice] = useState<string | null>(null);

  const refresh = useCallback(async () => {
    try {
      const [hospList, handoffList, state] = await Promise.all([
        api.listHospitals(),
        api.listHandoffs(),
        api.getDispatchState(),
      ]);
      setHospitals(hospList);
      setHandoffs(handoffList);
      setIncidents(state.incidents);
      setAmbulances(state.ambulances);
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Failed to load hospital board');
    }
  }, []);

  useEffect(() => {
    void refresh();
    const disconnect = connectRescueWebSocket(['/topic/hospital', '/topic/dispatch', '/topic/telemetry'], () => {
      void refresh();
    });
    return disconnect;
  }, [refresh]);

  async function ensureHospitalAuth() {
    const auth = getStoredAuth();
    if (!auth) {
      await api.login('dispatcher', 'RescueDispatch2026!');
    }
  }

  async function handleReserveIcu(hospitalId: number) {
    try {
      await ensureHospitalAuth();
      const res = await api.reserveBed(hospitalId, 'ICU');
      setNotice(`Reserved ${res.bedCode} (${res.bedType}) via MySQL SELECT ... FOR UPDATE`);
      await refresh();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Reservation failed');
    }
  }

  async function handleToggleBed(hospitalId: number, bedId: number, currentStatus: string) {
    try {
      await ensureHospitalAuth();
      const target = currentStatus === 'AVAILABLE' ? 'OCCUPIED' : 'AVAILABLE';
      const res = await api.releaseOrToggleBed(hospitalId, bedId, target);
      setNotice(`Bed ${res.bedCode} -> ${res.status}`);
      await refresh();
    } catch (err) {
      setNotice(err instanceof Error ? err.message : 'Update failed');
    }
  }

  return (
    <div className="mx-auto max-w-[1400px] space-y-4 px-4 py-4 pb-24 md:pb-8">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-800 bg-slate-950/90 p-4">
        <div>
          <h1 className="flex items-center gap-2 text-base font-bold text-white">
            <Building2 className="h-5 w-5 text-[#10B981]" />
            Hospital ER Bed &amp; Pre-Arrival Handoff Board
          </h1>
          <p className="text-xs text-slate-400">
            Real-time MySQL SELECT ... FOR UPDATE bed inventory + incoming ambulance ETAs &amp; vitals
          </p>
        </div>
      </div>

      {notice && (
        <div className="rounded-lg border border-cyan-500/30 bg-cyan-950/30 px-3.5 py-2 text-xs text-cyan-200">
          {notice}
        </div>
      )}

      {/* Incoming Ambulances & Handoff Vitals */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <div className="rounded-xl border border-slate-800 bg-slate-950/90 p-4">
          <h2 className="mb-3 flex items-center gap-2 text-sm font-bold text-white">
            <AmbulanceIcon className="h-4 w-4 text-[#00E5FF]" />
            Incoming Ambulances &amp; ETAs
          </h2>
          {incidents.length === 0 ? (
            <p className="text-xs text-slate-400">No ambulances currently inbound.</p>
          ) : (
            <div className="space-y-2">
              {incidents.map((inc) => {
                const amb = ambulances.find((a) => a.id === inc.assignedAmbulanceId);
                const hosp = hospitals.find((h) => h.id === inc.assignedHospitalId);
                return (
                  <div
                    key={inc.id}
                    className="flex items-center justify-between rounded-lg border border-slate-800 bg-[#090D16] p-3 text-xs"
                  >
                    <div>
                      <div className="font-mono font-bold text-[#F43F5E]">
                        {inc.trackingCode} · {inc.severity}
                      </div>
                      <div className="text-slate-300">
                        Unit: {amb ? amb.callSign : `#${inc.assignedAmbulanceId}`} → {hosp ? hosp.code : `Hosp #${inc.assignedHospitalId}`}
                      </div>
                    </div>
                    <div className="text-right">
                      <div className="font-mono font-bold text-[#00E5FF]">ETA {inc.etaSeconds ?? '--'}s</div>
                      <div className="text-[11px] text-slate-400">{inc.status}</div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>

        <div className="rounded-xl border border-slate-800 bg-slate-950/90 p-4">
          <h2 className="mb-3 flex items-center gap-2 text-sm font-bold text-white">
            <HeartPulse className="h-4 w-4 text-[#F43F5E]" />
            Pre-Arrival Patient Handoff Packets
          </h2>
          {handoffs.length === 0 ? (
            <p className="text-xs text-slate-400">No vitals handoff packets received yet.</p>
          ) : (
            <div className="space-y-2">
              {handoffs.map((p) => (
                <div
                  key={p.id}
                  className="rounded-lg border border-slate-800 bg-[#090D16] p-3 text-xs"
                >
                  <div className="flex items-center justify-between">
                    <span className="font-mono font-bold text-[#00E5FF]">
                      Incident #{p.incidentId} · Unit #{p.ambulanceId}
                    </span>
                    <span className="font-mono text-slate-400">
                      SpO2 {p.spo2}% · BP {p.bloodPressure} · HR {p.heartRate} · GCS {p.gcsScore}
                    </span>
                  </div>
                  <div className="mt-1 text-slate-300">Interventions: {p.interventions}</div>
                  <div className="text-slate-400">Allergies: {p.allergies}</div>
                </div>
              ))}
            </div>
          )}
        </div>
      </div>

      {/* Hospital Beds Grid */}
      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        {hospitals.map((h) => (
          <div key={h.id} className="rounded-xl border border-slate-800 bg-slate-950/90 p-4">
            <div className="flex items-start justify-between gap-2">
              <div>
                <div className="flex items-center gap-2">
                  <span className="rounded bg-cyan-500/15 px-2 py-0.5 font-mono text-xs font-bold text-[#00E5FF]">
                    {h.code}
                  </span>
                  <h3 className="text-sm font-bold text-white">{h.name}</h3>
                </div>
                <p className="mt-0.5 text-xs text-slate-400">{h.address}</p>
                <div className="mt-1.5 flex flex-wrap gap-1">
                  {h.capabilities.map((c) => (
                    <span
                      key={c}
                      className="rounded border border-slate-700 bg-slate-900 px-1.5 py-0.5 font-mono text-[10px] text-slate-300"
                    >
                      {c}
                    </span>
                  ))}
                </div>
              </div>
              <button
                type="button"
                onClick={() => void handleReserveIcu(h.id)}
                className="shrink-0 rounded-lg border border-emerald-500/40 bg-emerald-500/10 px-2.5 py-1.5 text-xs font-semibold text-[#10B981] hover:bg-emerald-500/20"
              >
                Lock Next Bed
              </button>
            </div>

            <div className="mt-3 grid grid-cols-2 gap-2 sm:grid-cols-3">
              {h.beds.map((b) => {
                const avail = b.status === 'AVAILABLE';
                return (
                  <button
                    key={b.id}
                    type="button"
                    onClick={() => void handleToggleBed(h.id, b.id, b.status)}
                    className={`flex items-center justify-between rounded-lg border px-2.5 py-2 text-left text-xs transition ${
                      avail
                        ? 'border-emerald-500/30 bg-emerald-500/10 text-[#10B981]'
                        : b.status === 'RESERVED'
                          ? 'border-amber-500/30 bg-amber-500/10 text-[#F59E0B]'
                          : 'border-rose-500/30 bg-rose-500/10 text-[#F43F5E]'
                    }`}
                  >
                    <div>
                      <div className="font-mono font-bold">{b.bedCode}</div>
                      <div className="text-[10px] opacity-80">
                        {b.bedType} · {b.status}
                      </div>
                    </div>
                    <BedDouble className="h-3.5 w-3.5 shrink-0" />
                  </button>
                );
              })}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
