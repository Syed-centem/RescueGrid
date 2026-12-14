import type {
  AuthSession,
  DeltaEvent,
  HospitalView,
  InternalsMetrics,
  PatientHandoffPacket,
  RouteComparison,
} from '../types';

const AUTH_STORAGE_KEY = 'rescuegrid.auth';
export const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.replace(/\/$/, '') ?? '';

export function getStoredAuth(): AuthSession | null {
  try {
    const raw = localStorage.getItem(AUTH_STORAGE_KEY);
    return raw ? (JSON.parse(raw) as AuthSession) : null;
  } catch {
    return null;
  }
}

export function setStoredAuth(session: AuthSession | null): void {
  if (session) {
    localStorage.setItem(AUTH_STORAGE_KEY, JSON.stringify(session));
  } else {
    localStorage.removeItem(AUTH_STORAGE_KEY);
  }
}

export function makeIdempotencyKey(prefix = 'rg'): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `${prefix}-${crypto.randomUUID()}`;
  }
  return `${prefix}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

async function apiFetch<T>(path: string, init: RequestInit = {}): Promise<T> {
  const auth = getStoredAuth();
  const headers = new Headers(init.headers);
  if (!headers.has('Content-Type') && init.body) {
    headers.set('Content-Type', 'application/json');
  }
  if (auth?.token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${auth.token}`);
  }
  const resp = await fetch(`${API_BASE_URL}${path}`, { ...init, headers });
  const text = await resp.text();
  const data = text ? JSON.parse(text) : {};
  if (!resp.ok) {
    throw new Error(data?.error || data?.reason || `HTTP ${resp.status}`);
  }
  return data as T;
}

export const api = {
  login: async (username: string, password: string): Promise<AuthSession> => {
    const session = await apiFetch<AuthSession>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    });
    setStoredAuth(session);
    return session;
  },

  getMapGraph: () =>
    apiFetch<{
      source: string;
      nodes: import('../types').RoadNode[];
      edges: import('../types').RoadEdge[];
      signals: import('../types').TrafficSignal[];
      hospitals: HospitalView[];
      ambulances: import('../types').Ambulance[];
    }>('/api/map/graph'),

  loadOverpassRegion: (minLat: number, minLng: number, maxLat: number, maxLng: number) =>
    apiFetch<{
      source: string;
      nodesLoaded: number;
      edgesLoaded: number;
      circuitBreakerFallback: boolean;
    }>(`/api/map/load-region?minLat=${minLat}&minLng=${minLng}&maxLat=${maxLat}&maxLng=${maxLng}`, {
      method: 'POST',
    }),

  toggleRoadBlock: (edgeId: number, blocked: boolean) =>
    apiFetch<{ edgeId: number; blocked: boolean; reroutedIncidents: number }>(
      `/api/map/edges/${edgeId}/block`,
      {
        method: 'PATCH',
        body: JSON.stringify({ blocked }),
      }
    ),

  searchLocations: (q: string) =>
    apiFetch<Array<{ label: string; kind: string; lat: number; lng: number; editDistance: number; prefixMatch: boolean }>>(
      `/api/map/search?q=${encodeURIComponent(q)}&limit=8`
    ),

  getDispatchState: () =>
    apiFetch<{
      incidents: import('../types').SosIncident[];
      heapOrder: import('../types').HeapPriorityItem[];
      ambulances: import('../types').Ambulance[];
      signals: import('../types').TrafficSignal[];
      hospitals: HospitalView[];
    }>('/api/dispatch/state'),

  submitSos: (
    payload: {
      callerName: string;
      callerPhone: string;
      lat: number;
      lng: number;
      locationLabel: string;
      severity: string;
      requiredCapability: string;
    },
    idempotencyKey = makeIdempotencyKey('sos')
  ) =>
    apiFetch<{
      incident: import('../types').SosIncident;
      assignment: Record<string, unknown>;
      routePath: import('../types').RoutePoint[];
      preemptedSignalIds: number[];
      idempotentReplay: boolean;
    }>('/api/sos', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: JSON.stringify(payload),
    }),

  submitMassCasualty: (
    items: Array<{
      callerName: string;
      callerPhone: string;
      lat: number;
      lng: number;
      locationLabel: string;
      severity: string;
      requiredCapability: string;
    }>
  ) =>
    apiFetch<{ allocations: Array<Record<string, unknown>> }>('/api/sos/mass-casualty', {
      method: 'POST',
      body: JSON.stringify(items),
    }),

  trackSos: (trackingCode: string) =>
    apiFetch<{
      incident: import('../types').SosIncident;
      ambulance: import('../types').Ambulance | Record<string, never>;
    }>(`/api/sos/${encodeURIComponent(trackingCode)}`),

  upgradeIncidentSeverity: (incidentId: number, severity: string) =>
    apiFetch<import('../types').SosIncident>(`/api/dispatch/incidents/${incidentId}/severity`, {
      method: 'PATCH',
      body: JSON.stringify({ severity }),
    }),

  compareRoutes: (incidentId: number) =>
    apiFetch<RouteComparison>(`/api/dispatch/incidents/${incidentId}/route-compare`, {
      method: 'POST',
    }),

  fenceAndRedispatchUnit: (ambulanceId: number) =>
    apiFetch<{ ambulanceId: number; newEpoch: number; redispatched: boolean }>(
      `/api/dispatch/units/${ambulanceId}/fence-redispatch`,
      { method: 'POST' }
    ),

  bridgeTcpFrame: (payload: {
    ambulanceId: number;
    lat: number;
    lng: number;
    speedKmh: number;
    flags?: number;
  }) =>
    apiFetch<{ accepted: boolean; tcpPort: number; bytesSent: number; seqNo: number; epoch: number }>(
      '/api/telemetry/bridge-frame',
      {
        method: 'POST',
        body: JSON.stringify({ flags: 1, ...payload }),
      }
    ),

  updateResponderStatus: (payload: {
    ambulanceId: number;
    incidentId: number;
    status: string;
    idempotencyKey: string;
    clientSeq: number;
  }) =>
    apiFetch<{ replayed: boolean; incidentId: number; status: string }>('/api/responder/status', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  submitHandoff: (payload: {
    incidentId: number;
    ambulanceId: number;
    hospitalId: number;
    spo2: number;
    bloodPressure: string;
    heartRate: number;
    gcsScore: number;
    allergies: string;
    interventions: string;
    notes: string;
  }) =>
    apiFetch<PatientHandoffPacket>('/api/responder/handoff', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  syncOfflineMutations: (
    mutations: Array<{
      idempotencyKey: string;
      ambulanceId: number;
      clientSeq: number;
      mutationType: string;
      payload: Record<string, unknown>;
    }>
  ) =>
    apiFetch<{ applied: number; deduplicated: number; reconciledSeqs: number[] }>(
      '/api/responder/offline-sync',
      {
        method: 'POST',
        body: JSON.stringify(mutations),
      }
    ),

  listHospitals: () => apiFetch<HospitalView[]>('/api/hospitals'),

  listHandoffs: (hospitalId?: number) =>
    apiFetch<PatientHandoffPacket[]>(
      hospitalId ? `/api/hospitals/handoffs?hospitalId=${hospitalId}` : '/api/hospitals/handoffs'
    ),

  reserveBed: (hospitalId: number, bedType = 'ICU', incidentId?: number) =>
    apiFetch<{ reserved: boolean; bedId: number; bedCode: string; bedType: string; status: string }>(
      `/api/hospitals/${hospitalId}/beds/reserve`,
      {
        method: 'POST',
        body: JSON.stringify({ bedType, incidentId }),
      }
    ),

  releaseOrToggleBed: (hospitalId: number, bedId: number, status?: string) =>
    apiFetch<{ bedId: number; bedCode: string; bedType: string; status: string }>(
      `/api/hospitals/${hospitalId}/beds/${bedId}/release`,
      {
        method: 'POST',
        body: JSON.stringify({ status }),
      }
    ),

  getEventsSince: (seqNo: number) =>
    apiFetch<{ currentSeqNo: number; events: DeltaEvent[] }>(`/api/events/since/${seqNo}`),

  getInternalsMetrics: () => apiFetch<InternalsMetrics>('/api/internals/metrics'),
};
