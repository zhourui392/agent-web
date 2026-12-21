package com.example.agentweb.interfaces.subagent;

import com.example.agentweb.domain.subagent.SubAgentInUseException;
import com.example.agentweb.domain.subagent.SubAgentRevisionNotFoundException;
import com.example.agentweb.domain.subagent.SubAgentUnavailableException;
import com.example.agentweb.domain.subagent.SubAgentVersionConflictException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 子 agent 接口的状态投影。
 *
 * @author alex
 * @since 2026-11-07
 */
@RestControllerAdvice
public class SubAgentExceptionHandler {

    @ExceptionHandler({SubAgentUnavailableException.class,
            SubAgentRevisionNotFoundException.class})
    public ResponseEntity<Map<String, Object>> notFound(RuntimeException failure) {
        return response(HttpStatus.NOT_FOUND, "SUB_AGENT_UNAVAILABLE",
                "子 agent 不可用");
    }

    @ExceptionHandler(SubAgentVersionConflictException.class)
    public ResponseEntity<Map<String, Object>> conflict(
            SubAgentVersionConflictException failure) {
        return response(HttpStatus.CONFLICT, "SUB_AGENT_VERSION_CONFLICT",
                "子 agent 配置已被其他管理员修改");
    }

    /**
     * 将活动任务或模式引用阻止删除的异常映射为 409 冲突响应。
     *
     * @param failure 引用占用异常
     * @return 409 错误响应
     */
    @ExceptionHandler(SubAgentInUseException.class)
    public ResponseEntity<Map<String, Object>> inUse(SubAgentInUseException failure) {
        return response(HttpStatus.CONFLICT, "SUB_AGENT_IN_USE", failure.getMessage());
    }

    private ResponseEntity<Map<String, Object>> response(
            HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("code", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
