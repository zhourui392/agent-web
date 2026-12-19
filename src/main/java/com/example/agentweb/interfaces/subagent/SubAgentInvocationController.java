package com.example.agentweb.interfaces.subagent;

import com.example.agentweb.app.subagent.SubAgentInvocationAppService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 普通聊天中的子 agent 调用状态与单项停止入口。
 *
 * @author alex
 * @since 2026-11-07
 */
@RestController
@RequestMapping(path = "/api/chat/runs", produces = MediaType.APPLICATION_JSON_VALUE)
public class SubAgentInvocationController {

    private final SubAgentInvocationAppService appService;

    public SubAgentInvocationController(SubAgentInvocationAppService appService) {
        this.appService = appService;
    }

    @GetMapping("/{runId}/invocations")
    public List<SubAgentInvocationAppService.SubAgentInvocationView> list(
            @PathVariable("runId") String runId) {
        return appService.list(runId);
    }

    @PostMapping("/{runId}/invocations/{invocationId}/stop")
    public ResponseEntity<SubAgentInvocationAppService.SubAgentInvocationView> stop(
            @PathVariable("runId") String runId,
            @PathVariable("invocationId") String invocationId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(appService.stop(runId, invocationId));
    }
}
