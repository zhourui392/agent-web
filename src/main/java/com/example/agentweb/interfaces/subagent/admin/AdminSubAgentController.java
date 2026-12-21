package com.example.agentweb.interfaces.subagent.admin;

import com.example.agentweb.app.subagent.SubAgentAdminAppService;
import com.example.agentweb.domain.auth.LoginUser;
import com.example.agentweb.domain.auth.UserContext;
import com.example.agentweb.domain.subagent.SubAgentCapabilitySelection;
import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentHookDefinition;
import com.example.agentweb.domain.subagent.SubAgentRevision;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员子 agent 配置接口。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@RestController
@RequestMapping(path = "/api/admin/sub-agents", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminSubAgentController {

    private final SubAgentAdminAppService appService;
    private final UserContext userContext;

    /**
     * 构造管理员子 agent 控制器。
     *
     * @param appService 管理应用服务
     * @param userContext 当前用户上下文
     */
    public AdminSubAgentController(SubAgentAdminAppService appService,
                                   UserContext userContext) {
        this.appService = appService;
        this.userContext = userContext;
    }

    /**
     * 查询全部子 agent 定义。
     *
     * @return 定义列表
     */
    @GetMapping
    public List<Map<String, Object>> findAll() {
        return appService.findAll().stream().map(this::response).toList();
    }

    /**
     * 查询单个子 agent 定义。
     *
     * @param id 角色 ID
     * @return 定义响应
     */
    @GetMapping("/{id}")
    public Map<String, Object> findOne(@PathVariable("id") String id) {
        return response(appService.find(id));
    }

    /**
     * 创建新的子 agent 草稿。
     *
     * @param request 草稿请求
     * @return 创建后的定义响应
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> create(@Valid @RequestBody SubAgentAdminRequest request) {
        LoginUser administrator = requireAdministrator();
        return response(appService.create(request.toInput(), administrator.getUserId()));
    }

    /**
     * 保存子 agent 草稿。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁版本
     * @param request 草稿请求
     * @return 更新后的定义响应
     */
    @PutMapping(path = "/{id}/draft", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> saveDraft(
            @PathVariable("id") String id,
            @RequestHeader("If-Match") long expectedVersion,
            @Valid @RequestBody SubAgentAdminRequest request) {
        LoginUser administrator = requireAdministrator();
        return response(appService.saveDraft(
                id, expectedVersion, request.toInput(), administrator.getUserId()));
    }

    /**
     * 发布子 agent 当前草稿。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁版本
     * @return 发布后的定义响应
     */
    @PostMapping("/{id}/publish")
    public Map<String, Object> publish(
            @PathVariable("id") String id,
            @RequestHeader("If-Match") long expectedVersion) {
        LoginUser administrator = requireAdministrator();
        return response(appService.publish(id, expectedVersion, administrator.getUserId()));
    }

    /**
     * 校验子 agent 本地配置与归档能力。
     *
     * @param id 角色 ID
     * @return 校验结果
     */
    @PostMapping("/{id}/validate")
    public Map<String, Object> validate(@PathVariable("id") String id) {
        requireAdministrator();
        SubAgentDefinition definition = appService.validate(id);
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("valid", true);
        response.put("localConfiguration", "PASSED");
        response.put("archivedCapabilities", "PASSED");
        response.put("agentType", definition.getDraft().getAgentType().name());
        response.put("runtime", "LOCAL_CLI");
        return response;
    }

    /**
     * 启用子 agent。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁版本
     * @return 更新后的定义响应
     */
    @PostMapping("/{id}/enable")
    public Map<String, Object> enable(
            @PathVariable("id") String id,
            @RequestHeader("If-Match") long expectedVersion) {
        LoginUser administrator = requireAdministrator();
        return response(appService.setEnabled(
                id, expectedVersion, true, administrator.getUserId()));
    }

    /**
     * 停用子 agent。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁版本
     * @return 更新后的定义响应
     */
    @PostMapping("/{id}/disable")
    public Map<String, Object> disable(
            @PathVariable("id") String id,
            @RequestHeader("If-Match") long expectedVersion) {
        LoginUser administrator = requireAdministrator();
        return response(appService.setEnabled(
                id, expectedVersion, false, administrator.getUserId()));
    }

    /**
     * 替换子 agent 授权用户集合。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁版本
     * @param request 授权请求
     * @return 更新后的定义响应
     */
    @PutMapping(path = "/{id}/grants", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> grants(
            @PathVariable("id") String id,
            @RequestHeader("If-Match") long expectedVersion,
            @Valid @RequestBody SubAgentGrantRequest request) {
        LoginUser administrator = requireAdministrator();
        return response(appService.replaceGrants(
                id, expectedVersion, request.getUserIds(), administrator.getUserId()));
    }

    /**
     * 按乐观锁版本删除不再被活动任务或编排模式引用的子 agent 定义。
     *
     * @param id              角色 ID
     * @param expectedVersion 乐观锁版本
     */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable("id") String id,
            @RequestHeader("If-Match") long expectedVersion) {
        LoginUser administrator = requireAdministrator();
        appService.delete(id, expectedVersion, administrator.getUserId());
    }

    private LoginUser requireAdministrator() {
        return userContext.currentUser().filter(LoginUser::isAdmin)
                .orElseThrow(() -> new IllegalStateException("administrator is required"));
    }

    private Map<String, Object> response(SubAgentDefinition definition) {
        SubAgentDraftConfig config = definition.getDraft();
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("id", definition.getId());
        response.put("agentType", config.getAgentType().name());
        response.put("mentionName", config.getMentionName());
        response.put("displayName", config.getDisplayName());
        response.put("description", config.getDescription());
        response.put("enabled", definition.isEnabled());
        response.put("version", definition.getVersion());
        response.put("publishedRevision", definition.getPublishedRevision() == null
                ? null : definition.getPublishedRevision().getRevision());
        response.put("configHash", definition.getPublishedRevision() == null
                ? null : definition.getPublishedRevision().getConfigurationHash());
        response.put("model", config.getModel());
        response.put("reasoningEffort", config.getReasoningEffort());
        response.put("contextWindowTokens", config.getContextWindowTokens());
        response.put("workspaceAccess", config.getWorkspaceAccess().name());
        response.put("skills", capabilities(config.getSkills()));
        response.put("mcpServers", capabilities(config.getMcpServers()));
        response.put("hooks", hooks(config.getHooks()));
        response.put("globalPrompt", config.getGlobalPrompt());
        response.put("allowedUserIds", definition.getAllowedUserIds());
        response.put("revisions", definition.getRevisions().stream()
                .map(this::revision).toList());
        response.put("createdAt", definition.getCreatedAt());
        response.put("updatedAt", definition.getUpdatedAt());
        return response;
    }

    private List<Map<String, Object>> capabilities(
            List<SubAgentCapabilitySelection> selections) {
        return selections.stream().map(value -> {
            Map<String, Object> response = new LinkedHashMap<String, Object>();
            response.put("identifier", value.getIdentifier());
            response.put("version", value.getVersion());
            response.put("required", value.isRequired());
            response.put("artifactHash", value.getArtifactHash());
            return response;
        }).toList();
    }

    private List<Map<String, Object>> hooks(List<SubAgentHookDefinition> values) {
        return values.stream().map(value -> {
            Map<String, Object> response = new LinkedHashMap<String, Object>();
            response.put("identifier", value.getIdentifier());
            response.put("event", value.getEvent());
            response.put("matcher", value.getMatcher());
            response.put("timeoutSeconds", value.getTimeoutSeconds());
            response.put("script", value.getScript());
            response.put("packageHash", value.getPackageHash());
            return response;
        }).toList();
    }

    private Map<String, Object> revision(SubAgentRevision revision) {
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        response.put("revision", revision.getRevision());
        response.put("configHash", revision.getConfigurationHash());
        response.put("publishedBy", revision.getPublishedBy());
        response.put("publishedAt", revision.getPublishedAt());
        return response;
    }
}
