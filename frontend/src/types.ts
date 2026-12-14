export interface RoadNode {
  id: number;
  osmNodeId: number;
  name: string | null;
  lat: number;
  lng: number;
  nodeType: string;
  source: string;
}

export interface RoadEdge {
  id: number;
  fromNodeId: number;
  toNodeId: number;
  streetName: string;
  highwayType: string;
  distanceMeters: number;
  speedLimitKmh: number;
  travelTimeSec: number;
  blocked: boolean;
  oneWay: boolean;
  source: string;
}

export interface TrafficSignal {
  id: number;
  nodeId: number;
  intersectionName: string;
  lat: number;
  lng: number;
  state: 'NORMAL' | 'GREEN_PREEMPTED' | string;
  preemptedIncidentId: number | null;
}

export interface BedView {
  id: number;
  bedCode: string;
  bedType: string;
  status: 'AVAILABLE' | 'RESERVED' | 'OCCUPIED' | string;
  reservedIncidentId: number | null;
}

export interface HospitalView {
  id: number;
  code: string;
  name: string;
  address: string;
  lat: number;
  lng: number;
  source: string;
  capabilities: string[];
  beds: BedView[];
  availableBeds: number;
}

export interface Ambulance {
  id: number;
  callSign: string;
  capability: string;
  status: string;
  lat: number;
  lng: number;
  speedKmh: number;
  headingDeg: number;
  fencingEpoch: number;
  lastSeqNo: number;
  assignedIncidentId: number | null;
}

export interface RoutePoint {
  nodeId: number;
  lat: number;
  lng: number;
  name: string | null;
}

export interface SosIncident {
  id: number;
  trackingCode: string;
  callerName: string;
  maskedPhone: string;
  lat: number;
  lng: number;
  locationLabel: string | null;
  severity: string;
  requiredCapability: string;
  status: string;
  probableDuplicate: boolean;
  assignedAmbulanceId: number | null;
  assignedHospitalId: number | null;
  reservedBedId: number | null;
  etaSeconds: number | null;
  route: RoutePoint[];
  createdAt: string;
}

export interface HeapPriorityItem {
  incidentId: number;
  trackingCode: string;
  severity: string;
  etaSeconds: number;
  priorityScore: number;
}

export interface PatientHandoffPacket {
  id: number;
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
  updatedAt: string;
}

export interface AuthSession {
  token: string;
  username: string;
  role: 'DISPATCHER' | 'HOSPITAL_ADMIN' | 'PARAMEDIC' | 'SYSTEM_ADMIN';
  fullName: string;
  hospitalId: number;
  ambulanceId: number;
}

export interface DeltaEvent {
  seqNo: number;
  topic: string;
  eventType: string;
  payload: Record<string, unknown>;
  timestamp: string;
}

export interface RouteResult {
  algorithm: string;
  reachable: boolean;
  path: RoutePoint[];
  exploredNodeIds: number[];
  exploredNodesCount: number;
  distanceMeters: number;
  durationSeconds: number;
  runtimeMicros: number;
}

export interface RouteComparison {
  astar: RouteResult;
  dijkstra: RouteResult;
}

export interface InternalsMetrics {
  dsa: Record<string, number | string>;
  os: Record<string, number | string | string[]>;
  network: Record<string, number | boolean>;
  resilienceAndSecurity: Record<string, number | string>;
}
