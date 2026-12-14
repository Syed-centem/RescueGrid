import { useEffect, useState } from 'react';
import { ChevronDown, ChevronUp, Cpu, Database, Network, ShieldCheck } from 'lucide-react';
import { api } from '../lib/api';
import type { InternalsMetrics } from '../types';

export function InternalsDrawer() {
  const [open, setOpen] = useState(true);
  const [metrics, setMetrics] = useState<InternalsMetrics | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    async function poll() {
      try {
        const snap = await api.getInternalsMetrics();
        if (active) {
          setMetrics(snap);
          setError(null);
        }
      } catch (err) {
        if (active) {
          setError(err instanceof Error ? err.message : 'Metrics unreachable');
        }
      }
    }
    void poll();
    const timer = window.setInterval(() => void poll(), 1000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, []);

  return (
    <section className="rounded-xl border border-slate-800 bg-slate-950/90">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className="flex w-full items-center justify-between px-4 py-3 text-left"
      >
        <div className="flex items-center gap-2.5">
          <Cpu className="h-4 w-4 text-[#00E5FF]" />
          <span className="text-sm font-semibold text-white">
            CS Internals &amp; Telemetry Inspector
          </span>
          <span className="rounded bg-slate-800 px-2 py-0.5 text-[11px] font-mono text-[#00E5FF]">
            1Hz Live JVM Counters
          </span>
        </div>
        {open ? (
          <ChevronUp className="h-4 w-4 text-slate-400" />
        ) : (
          <ChevronDown className="h-4 w-4 text-slate-400" />
        )}
      </button>

      {open && (
        <div className="border-t border-slate-800/80 p-4">
          {error && (
            <p className="mb-3 rounded border border-rose-500/30 bg-rose-500/10 px-3 py-1.5 text-xs text-[#F43F5E]">
              {error}
            </p>
          )}
          {!metrics ? (
            <div className="text-xs text-slate-400">Loading live JVM engine metrics...</div>
          ) : (
            <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-4">
              <MetricGroup
                title="Pillar 1 · DSA Engines"
                icon={<Cpu className="h-3.5 w-3.5 text-[#00E5FF]" />}
                entries={Object.entries(metrics.dsa)}
              />
              <MetricGroup
                title="Pillar 2 · OS & Locks"
                icon={<Database className="h-3.5 w-3.5 text-[#10B981]" />}
                entries={Object.entries(metrics.os)}
              />
              <MetricGroup
                title="Pillar 3 · Network & NIO"
                icon={<Network className="h-3.5 w-3.5 text-[#F59E0B]" />}
                entries={Object.entries(metrics.network)}
              />
              <MetricGroup
                title="Pillar 5/6 · Resilience & Crypto"
                icon={<ShieldCheck className="h-3.5 w-3.5 text-[#F43F5E]" />}
                entries={Object.entries(metrics.resilienceAndSecurity)}
              />
            </div>
          )}
        </div>
      )}
    </section>
  );
}

function MetricGroup({
  title,
  icon,
  entries,
}: {
  title: string;
  icon: React.ReactNode;
  entries: Array<[string, unknown]>;
}) {
  return (
    <div className="rounded-lg border border-slate-800/90 bg-[#090D16] p-3">
      <div className="mb-2 flex items-center gap-1.5 text-xs font-semibold text-slate-200">
        {icon}
        <span>{title}</span>
      </div>
      <div className="space-y-1">
        {entries.map(([k, v]) => {
          const display = Array.isArray(v)
            ? v.join(' -> ') || 'none'
            : typeof v === 'string' && v.length > 22
              ? `${v.slice(0, 12)}...${v.slice(-6)}`
              : String(v);
          return (
            <div key={k} className="flex items-center justify-between gap-2 text-[11px]">
              <span className="truncate font-mono text-slate-400">{k}</span>
              <span className="shrink-0 font-mono font-semibold text-slate-100">{display}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}
