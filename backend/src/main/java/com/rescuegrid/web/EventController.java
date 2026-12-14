package com.rescuegrid.web;

import com.rescuegrid.core.network.WebSocketDeltaBroadcaster;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/events")
public class EventController {

    private final WebSocketDeltaBroadcaster broadcaster;

    public EventController(WebSocketDeltaBroadcaster broadcaster) {
        this.broadcaster = broadcaster;
    }

    @GetMapping("/since/{seqNo}")
    public Map<String, Object> getEventsSince(@PathVariable long seqNo) {
        return Map.of(
                "currentSeqNo", broadcaster.getCurrentSeqNo(),
                "events", broadcaster.getEventsSince(seqNo)
        );
    }
}
