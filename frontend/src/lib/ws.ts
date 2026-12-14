import { Client } from '@stomp/stompjs';
import type { DeltaEvent } from '../types';
import { API_BASE_URL, api } from './api';

export function connectRescueWebSocket(
  topics: string[],
  onEvent: (event: DeltaEvent) => void,
  onStatusChange?: (connected: boolean) => void
): () => void {
  let lastSeqNo = 0;
  let active = true;

  let brokerURL: string;
  if (API_BASE_URL) {
    const u = new URL(API_BASE_URL);
    const proto = u.protocol === 'https:' ? 'wss:' : 'ws:';
    brokerURL = `${proto}//${u.host}/ws`;
  } else {
    const proto = window.location.protocol === 'https:' ? 'wss' : 'ws';
    brokerURL = `${proto}://${window.location.host}/ws`;
  }

  const client = new Client({
    brokerURL,
    reconnectDelay: 2000,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    onConnect: async () => {
      onStatusChange?.(true);
      // Catch up missed deltas deterministically on connect/reconnect
      try {
        const missed = await api.getEventsSince(lastSeqNo);
        for (const ev of missed.events) {
          lastSeqNo = Math.max(lastSeqNo, ev.seqNo);
          onEvent(ev);
        }
        lastSeqNo = Math.max(lastSeqNo, missed.currentSeqNo);
      } catch {
        // Ignore initial catch-up error
      }

      for (const topic of topics) {
        client.subscribe(topic, (frame) => {
          if (!active) return;
          try {
            const parsed = JSON.parse(frame.body) as DeltaEvent;
            if (typeof parsed.seqNo === 'number') {
              lastSeqNo = Math.max(lastSeqNo, parsed.seqNo);
            }
            onEvent(parsed);
          } catch {
            // ignore malformed frame
          }
        });
      }
    },
    onDisconnect: () => onStatusChange?.(false),
    onWebSocketClose: () => onStatusChange?.(false),
    onStompError: () => onStatusChange?.(false),
  });

  client.activate();
  return () => {
    active = false;
    void client.deactivate();
  };
}
