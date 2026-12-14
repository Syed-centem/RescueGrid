import { useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import {
  Activity,
  Ambulance,
  Building2,
  LogIn,
  LogOut,
  Radio,
  ShieldAlert,
  Wifi,
  WifiOff,
} from 'lucide-react';
import type { AuthSession } from '../types';
import { api, setStoredAuth } from '../lib/api';

interface NavBarProps {
  wsConnected: boolean;
  auth: AuthSession | null;
  onAuthChange: (session: AuthSession | null) => void;
}

const DEMO_USERS = [
  { label: 'Dispatcher', username: 'dispatcher', pass: 'RescueDispatch2026!' },
  { label: 'Paramedic 1', username: 'paramedic1', pass: 'RescueMedic2026!' },
  { label: 'Hospital ER', username: 'hospital1', pass: 'RescueHosp2026!' },
  { label: 'SysAdmin', username: 'admin', pass: 'RescueAdmin2026!' },
];

export function NavBar({ wsConnected, auth, onAuthChange }: NavBarProps) {
  const { pathname } = useLocation();
  const [loginOpen, setLoginOpen] = useState(false);
  const [username, setUsername] = useState('dispatcher');
  const [password, setPassword] = useState('RescueDispatch2026!');
  const [loginErr, setLoginErr] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const navItems = [
    { to: '/dispatch', label: 'Dispatch', icon: Radio },
    { to: '/sos', label: 'Public SOS', icon: ShieldAlert },
    { to: '/responder', label: 'Responder', icon: Ambulance },
    { to: '/hospital', label: 'Hospital ER', icon: Building2 },
  ];

  async function handleLogin(u: string, p: string) {
    setBusy(true);
    setLoginErr(null);
    try {
      const session = await api.login(u, p);
      onAuthChange(session);
      setLoginOpen(false);
    } catch (err) {
      setLoginErr(err instanceof Error ? err.message : 'Login failed');
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <header className="sticky top-0 z-40 border-b border-slate-800/90 bg-[#090D16]/95 backdrop-blur-md">
        <div className="mx-auto flex max-w-[1600px] items-center justify-between px-4 py-2.5">
          <div className="flex items-center gap-3">
            <Link to="/dispatch" className="flex items-center gap-2.5">
              <div className="flex h-9 w-9 items-center justify-center rounded-lg border border-cyan-500/40 bg-cyan-500/10 text-[#00E5FF]">
                <Activity className="h-5 w-5" />
              </div>
              <div>
                <div className="flex items-center gap-2 text-sm font-bold tracking-wider text-white uppercase">
                  RescueGrid
                  <span className="rounded bg-cyan-500/15 px-1.5 py-0.5 text-[10px] font-semibold text-[#00E5FF]">
                    LIVE
                  </span>
                </div>
                <p className="hidden text-[11px] text-slate-400 sm:block">
                  Real-Time Emergency Grid · TCP :9090 + STOMP + MySQL
                </p>
              </div>
            </Link>
          </div>

          <nav className="hidden items-center gap-1 md:flex">
            {navItems.map(({ to, label, icon: Icon }) => {
              const active = pathname === to;
              return (
                <Link
                  key={to}
                  to={to}
                  className={`flex items-center gap-2 rounded-lg px-3 py-1.5 text-sm font-medium transition ${
                    active
                      ? 'border border-cyan-500/40 bg-cyan-500/15 text-[#00E5FF]'
                      : 'text-slate-300 hover:bg-slate-800/70 hover:text-white'
                  }`}
                >
                  <Icon className="h-4 w-4" />
                  {label}
                </Link>
              );
            })}
          </nav>

          <div className="flex items-center gap-2">
            <span
              className={`inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-xs font-medium ${
                wsConnected
                  ? 'border-emerald-500/30 bg-emerald-500/10 text-[#10B981]'
                  : 'border-rose-500/30 bg-rose-500/10 text-[#F43F5E]'
              }`}
            >
              {wsConnected ? <Wifi className="h-3.5 w-3.5" /> : <WifiOff className="h-3.5 w-3.5" />}
              <span className="hidden sm:inline">{wsConnected ? 'WS Synced' : 'WS Offline'}</span>
            </span>

            {auth ? (
              <div className="flex items-center gap-2">
                <span className="hidden rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1 text-xs text-slate-200 lg:inline">
                  {auth.username} · <span className="text-[#00E5FF]">{auth.role}</span>
                </span>
                <button
                  type="button"
                  onClick={() => {
                    setStoredAuth(null);
                    onAuthChange(null);
                  }}
                  className="inline-flex items-center gap-1 rounded-lg border border-slate-700 bg-slate-900 px-2.5 py-1.5 text-xs font-medium text-slate-300 hover:border-rose-500/50 hover:text-white"
                >
                  <LogOut className="h-3.5 w-3.5" />
                  <span className="hidden sm:inline">Sign Out</span>
                </button>
              </div>
            ) : (
              <button
                type="button"
                onClick={() => setLoginOpen((v) => !v)}
                className="inline-flex items-center gap-1.5 rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-3 py-1.5 text-xs font-semibold text-[#00E5FF] hover:bg-cyan-500/20"
              >
                <LogIn className="h-3.5 w-3.5" />
                Role Sign-In
              </button>
            )}
          </div>
        </div>

        {loginOpen && (
          <div className="border-t border-slate-800 bg-slate-950/95 px-4 py-3">
            <div className="mx-auto flex max-w-[1600px] flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs font-semibold tracking-wide text-slate-400 uppercase">
                  Quick Role Login:
                </span>
                {DEMO_USERS.map((u) => (
                  <button
                    key={u.username}
                    type="button"
                    disabled={busy}
                    onClick={() => void handleLogin(u.username, u.pass)}
                    className="rounded-md border border-slate-700 bg-slate-900 px-2.5 py-1 text-xs font-medium text-slate-200 hover:border-cyan-400 hover:text-[#00E5FF]"
                  >
                    {u.label} ({u.username})
                  </button>
                ))}
              </div>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  void handleLogin(username, password);
                }}
                className="flex flex-wrap items-center gap-2"
              >
                <input
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder="username"
                  className="w-28 rounded-md border border-slate-700 bg-slate-900 px-2.5 py-1 text-xs text-white focus:border-cyan-400 focus:outline-none"
                />
                <input
                  type="password"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="password"
                  className="w-36 rounded-md border border-slate-700 bg-slate-900 px-2.5 py-1 text-xs text-white focus:border-cyan-400 focus:outline-none"
                />
                <button
                  type="submit"
                  disabled={busy}
                  className="rounded-md bg-[#00E5FF] px-3 py-1 text-xs font-bold text-slate-950 hover:bg-cyan-300"
                >
                  {busy ? 'Signing in...' : 'Authenticate'}
                </button>
                {loginErr && <span className="text-xs text-[#F43F5E]">{loginErr}</span>}
              </form>
            </div>
          </div>
        )}
      </header>

      {/* Mobile bottom navigation */}
      <nav className="fixed inset-x-0 bottom-0 z-40 grid grid-cols-4 border-t border-slate-800 bg-[#090D16]/95 backdrop-blur-md md:hidden">
        {navItems.map(({ to, label, icon: Icon }) => {
          const active = pathname === to;
          return (
            <Link
              key={to}
              to={to}
              className={`flex flex-col items-center gap-1 py-2.5 text-[11px] font-medium ${
                active ? 'text-[#00E5FF]' : 'text-slate-400'
              }`}
            >
              <Icon className="h-4 w-4" />
              <span>{label}</span>
            </Link>
          );
        })}
      </nav>
    </>
  );
}
