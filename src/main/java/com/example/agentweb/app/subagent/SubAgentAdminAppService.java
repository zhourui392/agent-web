package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentDraftConfig;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentUnavailableException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 子 agent 管理员配置、发布和授权用例。
 *
 * @author zhourui
 * @since 2026-11-07
 */
@Service
public class SubAgentAdminAppService {

    private final SubAgentRepository repository;
    private final SubAgentCapabilityPublisher capabilityPublisher;
    private final SubAgentReferenceQueryService referenceQueryService;
    private final Clock clock;

    /**
     * 构造子 agent 管理应用服务。
     *
     * @param repository            定义仓储
     * @param capabilityPublisher   能力归档器
     * @param referenceQueryService 删除前引用查询服务
     * @param clock                 时钟
     */
    public SubAgentAdminAppService(
            SubAgentRepository repository,
            SubAgentCapabilityPublisher capabilityPublisher,
            SubAgentReferenceQueryService referenceQueryService,
            Clock clock) {
        this.repository = repository;
        this.capabilityPublisher = capabilityPublisher;
        this.referenceQueryService = referenceQueryService;
        this.clock = clock;
    }

    /**
     * 查询全部子 agent 定义。
     *
     * @return 定义列表
     */
    @Transactional(readOnly = true)
    public List<SubAgentDefinition> findAll() {
        return repository.findAll();
    }

    /**
     * 按 ID 查询单个子 agent 定义。
     *
     * @param id 角色 ID
     * @return 角色定义
     */
    @Transactional(readOnly = true)
    public SubAgentDefinition find(String id) {
        return require(id);
    }

    /**
     * 创建新的子 agent 草稿。
     *
     * @param input 草稿输入
     * @param administratorId 操作管理员 ID
     * @return 已创建的定义
     */
    @Transactional
    public SubAgentDefinition create(SubAgentDraftInput input, String administratorId) {
        requireUniqueMention(input.getMentionName(), null);
        SubAgentDraftConfig config = config(input);
        SubAgentDefinition definition = SubAgentDefinition.create(
                UUID.randomUUID().toString(), config, clock.instant());
        repository.save(definition);
        return definition;
    }

    /**
     * 保存子 agent 草稿修改。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁期望版本
     * @param input 草稿输入
     * @param administratorId 操作管理员 ID
     * @return 更新后的定义
     */
    @Transactional
    public SubAgentDefinition saveDraft(String id, long expectedVersion,
                                        SubAgentDraftInput input,
                                        String administratorId) {
        SubAgentDefinition definition = require(id);
        requireUniqueMention(input.getMentionName(), id);
        SubAgentDraftConfig config = config(input);
        definition.saveDraft(expectedVersion, config, clock.instant());
        repository.save(definition);
        return definition;
    }

    /**
     * 发布当前草稿为不可变版本。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁期望版本
     * @param administratorId 操作管理员 ID
     * @return 更新后的定义
     */
    @Transactional
    public SubAgentDefinition publish(String id, long expectedVersion,
                                      String administratorId) {
        SubAgentDefinition definition = require(id);
        SubAgentDraftConfig resolved = capabilityPublisher.resolveAndArchive(
                definition.getDraft());
        definition.publish(expectedVersion, resolved, administratorId, clock.instant());
        repository.save(definition);
        return definition;
    }

    /**
     * 校验当前草稿与归档能力完整性。
     *
     * @param id 角色 ID
     * @return 校验通过的定义
     */
    @Transactional
    public SubAgentDefinition validate(String id) {
        SubAgentDefinition definition = require(id);
        capabilityPublisher.validateAndArchive(definition.getDraft());
        return definition;
    }

    /**
     * 启停已发布的子 agent。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁期望版本
     * @param enabled 目标启停状态
     * @param administratorId 操作管理员 ID
     * @return 更新后的定义
     */
    @Transactional
    public SubAgentDefinition setEnabled(String id, long expectedVersion,
                                         boolean enabled, String administratorId) {
        SubAgentDefinition definition = require(id);
        Instant now = clock.instant();
        if (enabled) {
            definition.enable(expectedVersion, now);
        } else {
            definition.disable(expectedVersion, now);
        }
        repository.save(definition);
        return definition;
    }

    /**
     * 替换指定子 agent 的可用用户授权集合。
     *
     * @param id 角色 ID
     * @param expectedVersion 乐观锁期望版本
     * @param userIds 授权用户 ID 集合
     * @param administratorId 操作管理员 ID
     * @return 更新后的定义
     */
    @Transactional
    public SubAgentDefinition replaceGrants(String id, long expectedVersion,
                                            Set<String> userIds,
                                            String administratorId) {
        SubAgentDefinition definition = require(id);
        Instant now = clock.instant();
        definition.replaceGrants(expectedVersion, userIds, now);
        repository.save(definition);
        repository.replaceGrants(id, definition.getAllowedUserIds(), administratorId, now);
        return definition;
    }

    /**
     * 按乐观锁版本删除不再被活动任务或编排模式引用的子 agent 定义。
     *
     * @param id              角色 ID
     * @param expectedVersion 乐观锁期望版本
     * @param administratorId 操作管理员 ID
     */
    @Transactional
    public void delete(String id, long expectedVersion, String administratorId) {
        SubAgentDefinition definition = require(id);
        SubAgentReferenceQueryService.SubAgentDeleteReferences refs =
                referenceQueryService.findDeleteReferences(id);
        definition.requireDeletable(
                expectedVersion, refs.totalActiveExecutions(), refs.referencingModeNames());
        repository.delete(id, expectedVersion);
    }

    private SubAgentDefinition require(String id) {
        return repository.findById(id).orElseThrow(() -> new SubAgentUnavailableException(id));
    }

    private void requireUniqueMention(String mentionName, String currentId) {
        repository.findByMentionName(mentionName).ifPresent(existing -> {
            if (currentId == null || !existing.getId().equals(currentId)) {
                throw new IllegalArgumentException("sub-agent mention name is already in use");
            }
        });
    }

    private SubAgentDraftConfig config(SubAgentDraftInput input) {
        return SubAgentDraftConfig.builder()
                .agentType(input.getAgentType())
                .mentionName(input.getMentionName())
                .displayName(input.getDisplayName())
                .description(input.getDescription())
                .endpoint(null)
                .credentialReference(null)
                .model(input.getModel())
                .reasoningEffort(input.getReasoningEffort())
                .contextWindowTokens(input.getContextWindowTokens())
                .skills(input.getSkills())
                .mcpServers(input.getMcpServers())
                .hooks(input.getHooks())
                .globalPrompt(input.getGlobalPrompt())
                .workspaceAccess(input.getWorkspaceAccess())
                .build();
    }
}
