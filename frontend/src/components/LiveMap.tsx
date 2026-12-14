import { useEffect, useMemo } from 'react';
import {
  CircleMarker,
  MapContainer,
  Polyline,
  Popup,
  TileLayer,
  Tooltip,
  useMap,
  useMapEvents,
} from 'react-leaflet';
import type {
  Ambulance,
  HospitalView,
  RoadEdge,
  RoadNode,
  RouteComparison,
  SosIncident,
  TrafficSignal,
} from '../types';

interface LiveMapProps {
  nodes: RoadNode[];
  edges: RoadEdge[];
  hospitals: HospitalView[];
  ambulances: Ambulance[];
  signals: TrafficSignal[];
  incidents: SosIncident[];
  center?: [number, number];
  zoom?: number;
  heightClass?: string;
  comparison?: RouteComparison | null;
  onToggleEdgeBlock?: (edge: RoadEdge) => void;
  onMapClick?: (lat: number, lng: number) => void;
  pickedPoint?: [number, number] | null;
}

function MapCenterSync({ center }: { center: [number, number] }) {
  const map = useMap();
  useEffect(() => {
    map.setView(center, map.getZoom(), { animate: true });
  }, [center[0], center[1], map]);
  return null;
}

function MapClickHandler({ onMapClick }: { onMapClick?: (lat: number, lng: number) => void }) {
  useMapEvents({
    click(e) {
      onMapClick?.(e.latlng.lat, e.latlng.lng);
    },
  });
  return null;
}

export function LiveMap({
  nodes,
  edges,
  hospitals,
  ambulances,
  signals,
  incidents,
  center = [37.7735, -122.419],
  zoom = 13,
  heightClass = 'h-[480px]',
  comparison,
  onToggleEdgeBlock,
  onMapClick,
  pickedPoint,
}: LiveMapProps) {
  const nodeMap = useMemo(() => {
    const m = new Map<number, RoadNode>();
    for (const n of nodes) m.set(n.id, n);
    return m;
  }, [nodes]);

  // Deduplicate reverse edges visually so clicking a street toggles cleanly
  const uniqueEdges = useMemo(() => {
    const seen = new Set<string>();
    const out: RoadEdge[] = [];
    for (const e of edges) {
      const key =
        e.fromNodeId < e.toNodeId
          ? `${e.fromNodeId}-${e.toNodeId}`
          : `${e.toNodeId}-${e.fromNodeId}`;
      if (!seen.has(key)) {
        seen.add(key);
        out.push(e);
      }
    }
    return out;
  }, [edges]);

  const astarExploredSet = useMemo(
    () => new Set(comparison?.astar.exploredNodeIds ?? []),
    [comparison]
  );
  const dijkstraExploredSet = useMemo(
    () => new Set(comparison?.dijkstra.exploredNodeIds ?? []),
    [comparison]
  );

  return (
    <div className={`relative w-full overflow-hidden rounded-xl border border-slate-800 ${heightClass}`}>
      <MapContainer center={center} zoom={zoom} className="h-full w-full">
        <MapCenterSync center={center} />
        <MapClickHandler onMapClick={onMapClick} />
        <TileLayer
          className="rescue-map-tiles"
          attribution="&copy; OpenStreetMap contributors"
          url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
        />

        {/* Road network edges (click to block/unblock live) */}
        {uniqueEdges.map((edge) => {
          const from = nodeMap.get(edge.fromNodeId);
          const to = nodeMap.get(edge.toNodeId);
          if (!from || !to) return null;
          return (
            <Polyline
              key={edge.id}
              positions={[
                [from.lat, from.lng],
                [to.lat, to.lng],
              ]}
              pathOptions={{
                color: edge.blocked ? '#F43F5E' : '#334155',
                weight: edge.blocked ? 5 : 3,
                opacity: edge.blocked ? 0.95 : 0.65,
                dashArray: edge.blocked ? '6 6' : undefined,
              }}
              eventHandlers={{
                click: () => onToggleEdgeBlock?.(edge),
              }}
            >
              <Tooltip sticky>
                <span className="text-xs font-medium">
                  {edge.streetName} ({Math.round(edge.distanceMeters)}m) ·{' '}
                  {edge.blocked ? 'BLOCKED (Click to clear)' : 'Open (Click to block)'}
                </span>
              </Tooltip>
            </Polyline>
          );
        })}

        {/* Optional Dijkstra vs A* Explored Node Overlay */}
        {comparison &&
          nodes.map((n) => {
            const inAstar = astarExploredSet.has(n.id);
            const inDijkstra = dijkstraExploredSet.has(n.id);
            if (!inAstar && !inDijkstra) return null;
            return (
              <CircleMarker
                key={`cmp-${n.id}`}
                center={[n.lat, n.lng]}
                radius={inAstar ? 5 : 4}
                pathOptions={{
                  color: inAstar ? '#10B981' : '#F59E0B',
                  fillColor: inAstar ? '#10B981' : '#F59E0B',
                  fillOpacity: inAstar ? 0.85 : 0.45,
                  weight: 1,
                }}
              >
                <Tooltip>
                  {n.name || `Node #${n.id}`} · {inAstar ? 'A* + Dijkstra' : 'Dijkstra only'}
                </Tooltip>
              </CircleMarker>
            );
          })}

        {/* Active A* Dispatch Route Polylines */}
        {incidents.map((inc) => {
          if (!inc.route || inc.route.length < 2) return null;
          const positions: [number, number][] = inc.route.map((p) => [p.lat, p.lng]);
          return (
            <Polyline
              key={`route-${inc.id}`}
              positions={positions}
              pathOptions={{
                color: '#00E5FF',
                weight: 5,
                opacity: 0.9,
              }}
            />
          );
        })}

        {/* Traffic Signals (Green-Corridor Preemption) */}
        {signals.map((sig) => {
          const green = sig.state === 'GREEN_PREEMPTED';
          return (
            <CircleMarker
              key={`sig-${sig.id}`}
              center={[sig.lat, sig.lng]}
              radius={green ? 7 : 4}
              pathOptions={{
                color: green ? '#10B981' : '#64748b',
                fillColor: green ? '#10B981' : '#475569',
                fillOpacity: 0.95,
                weight: 2,
              }}
            >
              <Popup>
                <div className="text-xs">
                  <div className="font-bold">{sig.intersectionName}</div>
                  <div>
                    Signal: <span className={green ? 'text-emerald-400' : ''}>{sig.state}</span>
                  </div>
                </div>
              </Popup>
            </CircleMarker>
          );
        })}

        {/* Hospitals */}
        {hospitals.map((h) => (
          <CircleMarker
            key={`hosp-${h.id}`}
            center={[h.lat, h.lng]}
            radius={9}
            pathOptions={{
              color: '#ffffff',
              fillColor: h.availableBeds > 0 ? '#10B981' : '#F59E0B',
              fillOpacity: 0.95,
              weight: 2,
            }}
          >
            <Popup>
              <div className="space-y-1 text-xs">
                <div className="font-bold text-white">{h.name}</div>
                <div className="text-slate-300">{h.address}</div>
                <div className="text-emerald-400">
                  Available Beds: {h.availableBeds} / {h.beds.length}
                </div>
                <div className="text-cyan-300">Caps: {h.capabilities.join(', ')}</div>
              </div>
            </Popup>
          </CircleMarker>
        ))}

        {/* Live Ambulances */}
        {ambulances.map((a) => {
          const color =
            a.status === 'AVAILABLE'
              ? '#10B981'
              : a.status === 'OFFLINE'
                ? '#F43F5E'
                : '#00E5FF';
          return (
            <CircleMarker
              key={`amb-${a.id}`}
              center={[a.lat, a.lng]}
              radius={8}
              pathOptions={{
                color: '#090D16',
                fillColor: color,
                fillOpacity: 1,
                weight: 2,
              }}
            >
              <Popup>
                <div className="space-y-1 text-xs">
                  <div className="font-bold text-[#00E5FF]">
                    {a.callSign} ({a.capability})
                  </div>
                  <div>Status: {a.status}</div>
                  <div>
                    Speed: {a.speedKmh.toFixed(1)} km/h · Epoch #{a.fencingEpoch}
                  </div>
                  <div>Seq: {a.lastSeqNo}</div>
                </div>
              </Popup>
            </CircleMarker>
          );
        })}

        {/* Active SOS Incidents */}
        {incidents.map((inc) => (
          <CircleMarker
            key={`inc-${inc.id}`}
            center={[inc.lat, inc.lng]}
            radius={10}
            pathOptions={{
              color: '#F43F5E',
              fillColor: '#F43F5E',
              fillOpacity: 0.75,
              weight: 3,
            }}
          >
            <Popup>
              <div className="space-y-1 text-xs">
                <div className="font-bold text-[#F43F5E]">
                  {inc.trackingCode} · {inc.severity}
                </div>
                <div>{inc.locationLabel || 'Emergency Location'}</div>
                <div>
                  Status: {inc.status} · ETA: {inc.etaSeconds ?? '--'}s
                </div>
                <div>Caller: {inc.callerName} ({inc.maskedPhone})</div>
              </div>
            </Popup>
          </CircleMarker>
        ))}

        {/* Caller Pin Picked on /sos */}
        {pickedPoint && (
          <CircleMarker
            center={pickedPoint}
            radius={9}
            pathOptions={{
              color: '#F59E0B',
              fillColor: '#F59E0B',
              fillOpacity: 0.8,
              weight: 3,
            }}
          >
            <Tooltip permanent>Selected SOS Pin</Tooltip>
          </CircleMarker>
        )}
      </MapContainer>
    </div>
  );
}
