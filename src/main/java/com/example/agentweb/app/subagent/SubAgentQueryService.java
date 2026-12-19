package com.example.agentweb.app.subagent;

import com.example.agentweb.domain.subagent.SubAgentDefinition;
import com.example.agentweb.domain.subagent.SubAgentRepository;
import com.example.agentweb.domain.subagent.SubAgentRevision;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 普通用户可用子 agent 查询。
 *
 * @author alex
 * @since 2026-11-07
 */
@Service
public class SubAgentQueryService {

    private final SubAgentRepository repository;

    public SubAgentQueryService(SubAgentRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<AvailableSubAgent> findAvailable(String userId) {
        return repository.findAll().stream()
                .filter(definition -> definition.isAvailableTo(userId))
                .map(definition -> new AvailableSubAgent(
                        definition, definition.getPublishedRevision()))
                .toList();
    }

    public record AvailableSubAgent(SubAgentDefinition definition,
                                    SubAgentRevision revision) {
    }
}
