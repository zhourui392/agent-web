package com.example.agentweb.app.schedule;

import com.example.agentweb.app.agentrun.port.AgentGateway;
import com.example.agentweb.app.agentrun.AgentRunContext;
import com.example.agentweb.app.agentrun.PromptAssemblyResult;
import com.example.agentweb.app.agentrun.PromptAssemblyService;
import com.example.agentweb.app.agentrun.RunForm;
import com.example.agentweb.app.agentrun.RunRecallPolicyFactory;
import com.example.agentweb.app.chat.StreamChunkHandler;
import com.example.agentweb.domain.auth.CurrentUserProvider;
import com.example.agentweb.domain.refinery.SourceType;
import com.example.agentweb.domain.shared.AgentType;
import com.example.agentweb.domain.chat.ChatMessage;
import com.example.agentweb.domain.chat.ChatSession;
import com.example.agentweb.domain.schedule.CronExpression;
import com.example.agentweb.domain.schedule.ScheduledTask;
import com.example.agentweb.domain.schedule.ScheduledTaskRepository;
import com.example.agentweb.domain.chat.SessionCache;
import com.example.agentweb.domain.chat.SessionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;

/**
 * 定时任务应用服务实现，管理定时任务的 CRUD 和执行。
 * <p>任务执行时会创建独立 {@link ChatSession}，通过 {@link AgentGateway} 调用 CLI Agent，
 * 并将结果持久化为对话记录。</p>
 * @author zhourui(V33215020)
 */
@Service
@Slf4j
public class ScheduledTaskServiceImpl implements ScheduledTaskService {

    private final ScheduledTaskRepository taskRepo;
    private final SessionRepository sessionRepository;
    private final SessionCache sessionCache;
    private final AgentGateway gateway;
    private final CurrentUserProvider currentUserProvider;
    private final PromptAssemblyService promptAssemblyService;
    private final RunRecallPolicyFactory runRecallPolicyFactory;
    private final Clock clock;
    private ScheduledTaskRegistrar taskRegistrar;

    public ScheduledTaskServiceImpl(ScheduledTaskRepository taskRepo,
                                    SessionRepository sessionRepository,
                                    SessionCache sessionCache,
                                    AgentGateway gateway,
                                    CurrentUserProvider currentUserProvider,
                                    PromptAssemblyService promptAssemblyService,
                                    RunRecallPolicyFactory runRecallPolicyFactory,
                                    @Qualifier("systemClock") Clock clock) {
        this.taskRepo = taskRepo;
        this.sessionRepository = sessionRepository;
        this.sessionCache = sessionCache;
        this.gateway = gateway;
        this.currentUserProvider = currentUserProvider;
        this.promptAssemblyService = promptAssemblyService;
        this.runRecallPolicyFactory = runRecallPolicyFactory;
        this.clock = clock;
    }

    /**
     * Setter injection to break the runtime registrar's circular lifecycle dependency.
     */
    public void setTaskRegistrar(ScheduledTaskRegistrar taskRegistrar) {
        this.taskRegistrar = taskRegistrar;
    }

    @Override
    public ScheduledTask create(String name, String cronExpr, String prompt, String workingDir) {
        return create(new ScheduledTaskCommand(name, cronExpr, prompt, workingDir, AgentType.CODEX));
    }

    @Override
    public ScheduledTask create(ScheduledTaskCommand command) {
        ScheduledTask task = ScheduledTask.create(command.getName(), CronExpression.parse(command.getCronExpr()),
                command.getPrompt(), command.getWorkingDir(), currentUserProvider.currentUserId(), clock.instant());
        if (command.getAgentType() != null) {
            task.assignAgentType(command.getAgentType(), clock.instant());
        }
        taskRepo.save(task);
        if (taskRegistrar != null) {
            taskRegistrar.refresh(task);
        }
        return task;
    }

    @Override
    public ScheduledTask update(String id, String name, String cronExpr, String prompt, String workingDir) {
        return update(id, new ScheduledTaskCommand(name, cronExpr, prompt, workingDir, null));
    }

    @Override
    public ScheduledTask update(String id, ScheduledTaskCommand command) {
        ScheduledTask task = taskRepo.findById(id);
        if (task == null) {
            throw new IllegalArgumentException("任务不存在: " + id);
        }
        task.revise(command.getName(), command.getCronExpr(), command.getPrompt(),
                command.getWorkingDir(), clock.instant());
        if (command.getAgentType() != null) {
            task.assignAgentType(command.getAgentType(), clock.instant());
        }
        taskRepo.update(task);
        if (taskRegistrar != null) {
            taskRegistrar.refresh(task);
        }
        return task;
    }

    @Override
    public void delete(String id) {
        taskRepo.deleteById(id);
        if (taskRegistrar != null) {
            taskRegistrar.cancel(id);
        }
    }

    @Override
    public void toggleEnabled(String id) {
        ScheduledTask task = taskRepo.findById(id);
        if (task == null) {
            throw new IllegalArgumentException("任务不存在: " + id);
        }
        task.toggle(clock.instant());
        taskRepo.update(task);
        if (taskRegistrar != null) {
            taskRegistrar.refresh(task);
        }
    }

    @Override
    public List<ScheduledTask> listAll() {
        return taskRepo.findAll();
    }

    @Override
    public ScheduledTask getById(String id) {
        return taskRepo.findById(id);
    }

    @Override
    public String executeTask(String taskId) {
        ScheduledTask task = taskRepo.findById(taskId);
        if (task == null) {
            throw new IllegalArgumentException("任务不存在: " + taskId);
        }
        return doExecute(task);
    }

    /**
     * Core execution logic shared by cron trigger and manual trigger.
     * Uses runStream (same as chat) so that output format, resumeId extraction,
     * and process management are fully consistent with interactive conversations.
     */
    String doExecute(ScheduledTask task) {
        log.info("Executing scheduled task: {} ({})", task.getName(), task.getId());
        AgentType agentType = task.getAgentType();
        final ChatSession session = ChatSession.forTask(task.getName(), agentType, task.getWorkingDir());
        // 透传任务归属到对话会话, 使执行产生的对话记录挂在任务创建者名下(后台执行无登录上下文, 只能取自任务)
        session.setUserId(task.getUserId());
        sessionCache.save(session);
        sessionRepository.saveSession(session);

        // Persist user message (the prompt)
        sessionRepository.addMessage(session.getId(), new ChatMessage("user", task.getPrompt()));

        final StreamChunkHandler handler = new StreamChunkHandler(sessionRepository, session.getId(), gateway, agentType);
        PromptAssemblyResult prompt = assemblePrompt(task);

        try {
            gateway.runStream(agentType, task.getWorkingDir(), prompt.getPrompt(),
                    session.getId(), null, null,
                    0L,
                    handler.onChunk(null),
                    handler.onExit(null));
        } catch (Exception e) {
            log.error("Scheduled task execution failed: {} ({})", task.getName(), task.getId(), e);
            sessionRepository.addMessage(session.getId(), new ChatMessage("assistant", "[error] " + e.getMessage()));
        }

        task.recordRun(session.getId(), clock.instant());
        taskRepo.update(task);
        log.info("Scheduled task completed: {} -> session {}", task.getName(), session.getId());
        return session.getId();
    }

    private PromptAssemblyResult assemblePrompt(ScheduledTask task) {
        AgentRunContext context = AgentRunContext.builder()
                .originalInput(task.getPrompt())
                .runForm(RunForm.SCHEDULED)
                .sourceDomain(SourceType.GENERAL)
                .agentType(task.getAgentType())
                .workingDir(task.getWorkingDir())
                .recallPolicy(runRecallPolicyFactory.forRun(RunForm.SCHEDULED, SourceType.GENERAL))
                .build();
        try {
            return promptAssemblyService.assemble(context);
        } catch (RuntimeException e) {
            log.warn("scheduled-task-prompt-assembly-failed taskId={} workingDir={} reason={}",
                    task.getId(), task.getWorkingDir(), e.getMessage(), e);
            return new PromptAssemblyResult(task.getPrompt(), "assembly-fallback",
                    java.util.Collections.emptyList(), null, null,
                    java.util.Collections.emptyList(), "none");
        }
    }
}
