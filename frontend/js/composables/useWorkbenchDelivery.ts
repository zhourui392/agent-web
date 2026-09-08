/**
 * Workbench 托管交付：候选加载、确认交接与刷新恢复。
 *
 * @author alex
 * @since 2026-09-08
 */
import { computed, ref, watch, type Ref } from 'vue';
import { ApiError } from '../api/client';
import {
  confirmDeliveryHandoff,
  getArtifactRevision,
  getDeliveryHandoff,
  listStageDeliveries,
  type DeliveryCandidateView,
  type DeliveryHandoffView,
  type DeliveryRevisionView,
} from '../api/workbench-delivery';
import type { WorkbenchStageView } from '../api/workbench';
import {
  boundRequirementStorageKey,
  classifyHandoffConflict,
  evaluateCandidateReadiness,
  handoffRecoveryStorageKey,
  handoffRequestFingerprint,
  isDeliveryFeatureUnavailable,
  parseBoundRequirement,
  readinessGapLabels,
  resolveHandoffIdempotencyKey,
  resolveHandoffTargetGeneration,
  resolveNewerCandidateNotice,
  resolveNextStageTarget,
  serializeBoundRequirement,
  shouldSilentRetryHandoff,
  type BoundRequirementBinding,
  type DeliveryFeatureAvailability,
  type DeliveryReadiness,
  type HandoffConflict,
  type HandoffIdempotencySession,
} from '../lib/workbench-delivery';

export interface UseWorkbenchDeliveryOptions {
  workbenchId: Ref<string | null>;
  workbenchVersion: Ref<number | null>;
  stages: Ref<ReadonlyArray<WorkbenchStageView>>;
  selectedStageInstanceIdentifier: Ref<string | null>;
  archived?: Ref<boolean>;
  onHandoffAccepted?: (result: {
    handoff: DeliveryHandoffView;
    targetStageInstanceIdentifier: string;
  }) => void;
  onWorkbenchVersion?: (version: number) => void;
}

export function useWorkbenchDelivery(options: UseWorkbenchDeliveryOptions) {
  const featureAvailability = ref<DeliveryFeatureAvailability>('unknown');
  const loading = ref(false);
  const confirming = ref(false);
  const errorMessage = ref('');
  const conflict = ref<HandoffConflict | null>(null);
  const candidates = ref<DeliveryCandidateView[]>([]);
  const contextVersion = ref(0);
  const selectedCandidateId = ref<string | null>(null);
  const boundRequirement = ref<BoundRequirementBinding | null>(null);
  const boundRevision = ref<DeliveryRevisionView | null>(null);
  const activeHandoff = ref<DeliveryHandoffView | null>(null);
  const workbenchBoundHint = ref<BoundRequirementBinding | null>(null);
  const relatedDraftCandidates = ref<DeliveryCandidateView[]>([]);
  let idempotencySession: HandoffIdempotencySession | null = null;
  let loadToken = 0;

  const selectedStage = computed(() => options.stages.value.find(
    stage => stage.stageInstanceIdentifier
      === options.selectedStageInstanceIdentifier.value,
  ) ?? null);

  const selectedCandidate = computed(() => candidates.value.find(
    candidate => candidate.candidateId === selectedCandidateId.value,
  ) ?? candidates.value[0] ?? null);

  const selectedReadiness = computed<DeliveryReadiness | null>(() => (
    selectedCandidate.value
      ? evaluateCandidateReadiness(selectedCandidate.value)
      : null
  ));

  const readinessGaps = computed(() => (
    selectedReadiness.value
      ? readinessGapLabels(selectedReadiness.value)
      : []
  ));

  const openQuestions = computed(() => (
    selectedReadiness.value?.openQuestions ?? []
  ));

  const targetStage = computed(() => {
    const current = options.selectedStageInstanceIdentifier.value;
    if (!current) return null;
    return resolveNextStageTarget(
      options.stages.value.map(stage => ({
        stageInstanceIdentifier: stage.stageInstanceIdentifier,
        displayName: stage.displayName,
        conversationGeneration: stage.conversationGeneration,
        sequenceNumber: stage.sequenceNumber,
      })),
      current,
    );
  });

  const newerCandidateNotice = computed(() => resolveNewerCandidateNotice({
    bound: boundRequirement.value ?? workbenchBoundHint.value,
    candidates: [
      ...candidates.value,
      ...relatedDraftCandidates.value,
    ],
  }));

  const panelVisible = computed(() => {
    if (featureAvailability.value !== 'enabled') return false;
    return candidates.value.length > 0
      || Boolean(boundRequirement.value)
      || Boolean(workbenchBoundHint.value)
      || Boolean(newerCandidateNotice.value)
      || Boolean(activeHandoff.value)
      || Boolean(errorMessage.value)
      || Boolean(conflict.value);
  });

  const canConfirm = computed(() => (
    panelVisible.value
      && !options.archived?.value
      && !confirming.value
      && Boolean(selectedCandidate.value)
      && Boolean(targetStage.value)
      && selectedReadiness.value?.ready === true
      && options.workbenchVersion.value != null
  ));

  watch(
    () => [
      options.workbenchId.value,
      options.selectedStageInstanceIdentifier.value,
      options.stages.value.map(stage => stage.stageInstanceIdentifier).join(','),
    ],
    () => {
      void refresh();
    },
    { flush: 'post' },
  );

  async function refresh(): Promise<void> {
    const workbenchId = options.workbenchId.value?.trim();
    const stageId = options.selectedStageInstanceIdentifier.value?.trim();
    const token = ++loadToken;
    candidates.value = [];
    selectedCandidateId.value = null;
    conflict.value = null;
    errorMessage.value = '';
    activeHandoff.value = null;
    boundRevision.value = null;
    relatedDraftCandidates.value = [];
    workbenchBoundHint.value = null;
    if (!workbenchId || !stageId) {
      featureAvailability.value = 'unknown';
      boundRequirement.value = null;
      return;
    }
    loading.value = true;
    try {
      await restoreBoundRequirement(workbenchId, stageId);
      workbenchBoundHint.value = readAnyBoundRequirement(workbenchId);
      await restorePendingHandoff(workbenchId);
      if (token !== loadToken) return;
      const listed = await listStageDeliveries(workbenchId, stageId);
      if (token !== loadToken) return;
      featureAvailability.value = 'enabled';
      candidates.value = listed.items ?? [];
      contextVersion.value = Number.isSafeInteger(listed.contextVersion)
        ? listed.contextVersion
        : 0;
      selectedCandidateId.value = candidates.value[0]?.candidateId ?? null;
      await loadRelatedDraftsForBound(workbenchId, token);
    } catch (error: unknown) {
      if (token !== loadToken) return;
      if (isDeliveryFeatureUnavailable(error)) {
        featureAvailability.value = 'disabled';
        candidates.value = [];
        return;
      }
      featureAvailability.value = 'unknown';
      errorMessage.value = error instanceof Error
        ? error.message
        : '加载交付候选失败';
    } finally {
      if (token === loadToken) loading.value = false;
    }
  }

  async function confirmAndHandoff(): Promise<void> {
    const workbenchId = options.workbenchId.value?.trim();
    const candidate = selectedCandidate.value;
    const target = targetStage.value;
    const workbenchVersion = options.workbenchVersion.value;
    if (!workbenchId || !candidate || !target || workbenchVersion == null) {
      return;
    }
    if (!canConfirm.value) return;

    const targetGeneration = resolveHandoffTargetGeneration(
      target.conversationGeneration,
    );
    const fingerprint = handoffRequestFingerprint({
      candidateId: candidate.candidateId,
      candidateVersion: candidate.version,
      expectedContextVersion: contextVersion.value,
      expectedWorkbenchVersion: workbenchVersion,
      targetStageInstanceIdentifier: target.stageInstanceIdentifier,
      targetConversationGeneration: targetGeneration,
    });
    idempotencySession = resolveHandoffIdempotencyKey(
      idempotencySession, fingerprint,
    );
    persistHandoffRecovery(workbenchId, {
      handoffId: null,
      idempotencyKey: idempotencySession.idempotencyKey,
      fingerprint,
      candidateId: candidate.candidateId,
      candidateTitle: candidate.title,
      targetStageInstanceIdentifier: target.stageInstanceIdentifier,
      targetConversationGeneration: targetGeneration,
    });

    confirming.value = true;
    conflict.value = null;
    errorMessage.value = '';
    try {
      const handoff = await confirmDeliveryHandoff(
        workbenchId,
        {
          candidateId: candidate.candidateId,
          candidateVersion: candidate.version,
          expectedContextVersion: contextVersion.value,
          targetStageInstanceIdentifier: target.stageInstanceIdentifier,
          targetConversationGeneration: targetGeneration,
        },
        idempotencySession.idempotencyKey,
        workbenchVersion,
      );
      activeHandoff.value = handoff;
      if (handoff.workbenchVersion > 0) {
        options.onWorkbenchVersion?.(handoff.workbenchVersion);
      }
      const binding: BoundRequirementBinding = {
        workbenchId,
        stageInstanceIdentifier: target.stageInstanceIdentifier,
        conversationGeneration: targetGeneration,
        handoffId: handoff.handoffId,
        artifactId: handoff.artifactId,
        artifactRevision: handoff.artifactRevision,
        title: candidate.title,
      };
      persistBoundRequirement(binding);
      persistHandoffRecovery(workbenchId, {
        handoffId: handoff.handoffId,
        idempotencyKey: idempotencySession.idempotencyKey,
        fingerprint,
        candidateId: candidate.candidateId,
        candidateTitle: candidate.title,
        targetStageInstanceIdentifier: target.stageInstanceIdentifier,
        targetConversationGeneration: targetGeneration,
      });
      idempotencySession = null;
      options.onHandoffAccepted?.({
        handoff,
        targetStageInstanceIdentifier: target.stageInstanceIdentifier,
      });
      await refresh();
    } catch (error: unknown) {
      const classified = classifyHandoffConflict(error);
      if (classified) {
        conflict.value = classified;
        // 明确禁止静默刷新重试；冲突后轮换幂等键，待用户手动再确认。
        if (!shouldSilentRetryHandoff(classified)) {
          idempotencySession = resolveHandoffIdempotencyKey(
            idempotencySession,
            fingerprint,
            { forceRotate: classified.kind === 'idempotency' },
          );
        }
        return;
      }
      errorMessage.value = error instanceof Error
        ? error.message
        : '确认交接失败';
    } finally {
      confirming.value = false;
    }
  }

  function selectCandidate(candidateId: string): void {
    selectedCandidateId.value = candidateId;
    conflict.value = null;
  }

  async function recoverFromHandoff(): Promise<void> {
    const workbenchId = options.workbenchId.value?.trim();
    if (!workbenchId) return;
    const recovery = readHandoffRecovery(workbenchId);
    if (!recovery?.handoffId) {
      await refresh();
      return;
    }
    try {
      const handoff = await getDeliveryHandoff(workbenchId, recovery.handoffId);
      activeHandoff.value = handoff;
      conflict.value = null;
      if (handoff.workbenchVersion > 0) {
        options.onWorkbenchVersion?.(handoff.workbenchVersion);
      }
      const binding: BoundRequirementBinding = {
        workbenchId,
        stageInstanceIdentifier: recovery.targetStageInstanceIdentifier,
        conversationGeneration: recovery.targetConversationGeneration,
        handoffId: handoff.handoffId,
        artifactId: handoff.artifactId,
        artifactRevision: handoff.artifactRevision,
        title: recovery.candidateTitle,
      };
      persistBoundRequirement(binding);
      await refresh();
    } catch (error: unknown) {
      if (error instanceof ApiError && error.status === 404) {
        clearHandoffRecovery(workbenchId);
      }
      errorMessage.value = error instanceof Error
        ? error.message
        : '恢复交接状态失败';
    }
  }

  async function restoreBoundRequirement(
    workbenchId: string,
    stageId: string,
  ): Promise<void> {
    const stage = options.stages.value.find(
      item => item.stageInstanceIdentifier === stageId,
    );
    const generation = resolveHandoffTargetGeneration(
      stage?.conversationGeneration ?? 0,
    );
    const stored = parseBoundRequirement(
      sessionStorage.getItem(
        boundRequirementStorageKey(workbenchId, stageId, generation),
      ),
    );
    if (!stored
      || stored.workbenchId !== workbenchId
      || stored.stageInstanceIdentifier !== stageId) {
      boundRequirement.value = null;
      boundRevision.value = null;
      return;
    }
    boundRequirement.value = stored;
    try {
      boundRevision.value = await getArtifactRevision(
        workbenchId, stored.artifactId, stored.artifactRevision,
      );
    } catch {
      boundRevision.value = null;
    }
  }

  async function restorePendingHandoff(workbenchId: string): Promise<void> {
    const recovery = readHandoffRecovery(workbenchId);
    if (!recovery?.handoffId) return;
    try {
      activeHandoff.value = await getDeliveryHandoff(
        workbenchId, recovery.handoffId,
      );
    } catch (error: unknown) {
      if (error instanceof ApiError && error.status === 404) {
        clearHandoffRecovery(workbenchId);
      }
    }
  }

  async function loadRelatedDraftsForBound(
    workbenchId: string,
    token: number,
  ): Promise<void> {
    const binding = boundRequirement.value ?? workbenchBoundHint.value;
    if (!binding) {
      relatedDraftCandidates.value = [];
      return;
    }
    const drafts: DeliveryCandidateView[] = [];
    for (const stage of options.stages.value) {
      if (stage.stageInstanceIdentifier
        === options.selectedStageInstanceIdentifier.value) {
        continue;
      }
      try {
        const listed = await listStageDeliveries(
          workbenchId, stage.stageInstanceIdentifier,
        );
        if (token !== loadToken) return;
        for (const item of listed.items ?? []) {
          if (item.artifactId === binding.artifactId
            && item.status === 'DRAFT') {
            drafts.push(item);
          }
        }
      } catch {
        // 其他阶段不可见时不影响当前阶段面板。
      }
    }
    if (token === loadToken) {
      relatedDraftCandidates.value = drafts;
    }
  }

  function readAnyBoundRequirement(
    workbenchId: string,
  ): BoundRequirementBinding | null {
    const prefix = `workbench.delivery.bound:${encodeURIComponent(workbenchId)}:`;
    for (let index = 0; index < sessionStorage.length; index += 1) {
      const key = sessionStorage.key(index);
      if (!key || !key.startsWith(prefix)) continue;
      const parsed = parseBoundRequirement(sessionStorage.getItem(key));
      if (parsed?.workbenchId === workbenchId) {
        return parsed;
      }
    }
    return null;
  }

  function persistBoundRequirement(binding: BoundRequirementBinding): void {
    sessionStorage.setItem(
      boundRequirementStorageKey(
        binding.workbenchId,
        binding.stageInstanceIdentifier,
        binding.conversationGeneration,
      ),
      serializeBoundRequirement(binding),
    );
    boundRequirement.value = binding;
  }

  interface HandoffRecoveryState {
    handoffId: string | null;
    idempotencyKey: string;
    fingerprint: string;
    candidateId: string;
    candidateTitle: string;
    targetStageInstanceIdentifier: string;
    targetConversationGeneration: number;
  }

  function persistHandoffRecovery(
    workbenchId: string,
    state: HandoffRecoveryState,
  ): void {
    sessionStorage.setItem(
      handoffRecoveryStorageKey(workbenchId),
      JSON.stringify(state),
    );
  }

  function readHandoffRecovery(
    workbenchId: string,
  ): HandoffRecoveryState | null {
    const raw = sessionStorage.getItem(handoffRecoveryStorageKey(workbenchId));
    if (!raw) return null;
    try {
      return JSON.parse(raw) as HandoffRecoveryState;
    } catch {
      return null;
    }
  }

  function clearHandoffRecovery(workbenchId: string): void {
    sessionStorage.removeItem(handoffRecoveryStorageKey(workbenchId));
  }

  return {
    featureAvailability,
    panelVisible,
    loading,
    confirming,
    errorMessage,
    conflict,
    candidates,
    contextVersion,
    selectedCandidateId,
    selectedCandidate,
    selectedReadiness,
    readinessGaps,
    openQuestions,
    targetStage,
    canConfirm,
    newerCandidateNotice,
    boundRequirement,
    boundRevision,
    activeHandoff,
    selectedStage,
    refresh,
    selectCandidate,
    confirmAndHandoff,
    recoverFromHandoff,
  };
}
