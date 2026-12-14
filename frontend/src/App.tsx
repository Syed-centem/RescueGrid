import { useEffect, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { NavBar } from './components/NavBar';
import { DispatchPage } from './pages/DispatchPage';
import { SosPage } from './pages/SosPage';
import { ResponderPage } from './pages/ResponderPage';
import { HospitalPage } from './pages/HospitalPage';
import { getStoredAuth } from './lib/api';
import { connectRescueWebSocket } from './lib/ws';
import type { AuthSession } from './types';

export function App() {
  const [wsConnected, setWsConnected] = useState(false);
  const [auth, setAuth] = useState<AuthSession | null>(() => getStoredAuth());

  useEffect(() => {
    const disconnect = connectRescueWebSocket(['/topic/telemetry'], () => {}, setWsConnected);
    return disconnect;
  }, []);

  return (
    <BrowserRouter>
      <div className="min-h-dvh bg-[#090D16] text-slate-100">
        <NavBar wsConnected={wsConnected} auth={auth} onAuthChange={setAuth} />
        <main>
          <Routes>
            <Route path="/" element={<Navigate to="/dispatch" replace />} />
            <Route path="/dispatch" element={<DispatchPage />} />
            <Route path="/sos" element={<SosPage />} />
            <Route path="/responder" element={<ResponderPage />} />
            <Route path="/hospital" element={<HospitalPage />} />
          </Routes>
        </main>
      </div>
    </BrowserRouter>
  );
}

export default App;
