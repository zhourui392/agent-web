import { expect, test, type Page, type Route } from '@playwright/test';

/**
 * T15：交付面板确认、刷新恢复与多视口可达性（API 全部 mock，不启 Maven/CLI）。
 *
 * @author alex
 * @since 2026-09-08
 */

const WORKBENCH_ID = 'workbench-delivery-e2e';
const OWNER_ID = 'owner-delivery-e2e';
const HASH = 'c'.repeat(64);
const NOW = 1_786_100_000_000;

const READY_JSON = JSON.stringify({
  goal: '修复登录超时',
  scope: { included: ['登录'], excluded: [] },
  requirements: [
    { id: 'R1', description: '可重试', decisionStatus: 'PROPOSED' },
  ],
  scenarios: [{
    id: 'S1',
    requirementIds: ['R1'],
    given: '超时',
    when: '重试',
    then: '成功',
  }],
  constraints: [],
  openQuestions: [],
});

const STAGES = [
  {
    stageInstanceIdentifier: 'stage-analysis',
    definitionIdentifier: 'analysis',
    definitionRevision: 2,
    definitionHash: HASH,
    snapshotHash: HASH,
    sequenceNumber: 10,
    displayName: '需求分析',
    description: '澄清目标和约束',
    allowedRunModes: ['DISCUSS_READ_ONLY'],
  },
  {
    stageInstanceIdentifier: 'stage-design',
    definitionIdentifier: 'design',
    definitionRevision: 3,
    definitionHash: HASH,
    snapshotHash: HASH,
    sequenceNumber: 20,
    displayName: '技术设计',
    description: '形成技术方案',
    allowedRunModes: ['DISCUSS_READ_ONLY'],
  },
] as const;

function detail() {
  return {
    id: WORKBENCH_ID,
    title: 'Delivery Workbench',
    originalGoal: '验证需求确认进入技术设计',
    agentType: 'CODEX',
    environment: 'test',
    activeWriteRunId: null,
    status: 'ACTIVE',
    createdAt: NOW,
    updatedAt: NOW,
    version: 5,
    repositoryScope: {
      scopeHash: HASH,
      primaryRepositoryKey: 'service-a',
      workspaceRoot: '/workspace/mock',
      repositories: [
        { repositoryKey: 'service-a', relativePath: 'service-a', primary: true },
      ],
    },
    creationSnapshot: {
      snapshotId: 'snapshot-delivery',
      topologyHash: HASH,
      stateHash: HASH,
      repositoryCount: 1,
    },
    stages: STAGES.map(stage => ({
      ...stage,
      status: 'IN_PROGRESS',
      conversationGeneration: 0,
      currentConversation: {
        sessionId: `session-${stage.stageInstanceIdentifier}`,
        generation: 0,
        createdAt: NOW,
        retiredAt: null,
      },
      conversationHistory: [],
      activeRun: null,
      lastActivityAt: null,
      completedAt: null,
    })),
  };
}

function listItem() {
  const workbench = detail();
  return {
    id: workbench.id,
    title: workbench.title,
    status: workbench.status,
    agentType: workbench.agentType,
    environment: workbench.environment,
    primaryRepositoryKey: workbench.repositoryScope.primaryRepositoryKey,
    repositoryCount: 1,
    activeWriteRunId: null,
    createdAt: workbench.createdAt,
    updatedAt: workbench.updatedAt,
    version: workbench.version,
  };
}

function candidate() {
  return {
    candidateId: 'cand-ready-1',
    artifactId: 'art-req-1',
    contractId: 'requirements.v1',
    title: '登录需求 v1',
    summary: '覆盖超时重试',
    canonicalJson: READY_JSON,
    markdownProjection: '# 登录需求\n',
    contentHash: HASH,
    status: 'DRAFT',
    version: 0,
    sourceRunId: 'run-req-1',
    sourceStageInstanceIdentifier: 'stage-analysis',
  };
}

async function json(route: Route, body: unknown, status = 200): Promise<void> {
  await route.fulfill({
    status,
    contentType: 'application/json',
    body: JSON.stringify(body),
  });
}

async function installDeliveryFixture(
  page: Page,
  options: {
    onHandoff?: (headers: Record<string, string>, body: unknown) => void;
  } = {},
): Promise<{ handoffPosts: number }> {
  const state = { handoffPosts: 0 };
  await page.route('**/api/**', async route => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname;
    const method = request.method();
    if (!path.startsWith('/api/')) {
      await route.continue();
      return;
    }

    if (path === '/api/auth/status') {
      await json(route, {
        authEnabled: true,
        authenticated: true,
        username: 'delivery-owner',
        userId: OWNER_ID,
        role: 'USER',
      });
      return;
    }
    if (path === '/api/workbenches' && method === 'GET') {
      await json(route, { items: [listItem()], nextCursor: null });
      return;
    }
    if (path === `/api/workbenches/${WORKBENCH_ID}` && method === 'GET') {
      await json(route, detail());
      return;
    }
    if (path === '/api/workbench/stage-definitions' && method === 'GET') {
      await json(route, {
        stageCatalogVersion: 3,
        stages: STAGES.map(stage => ({
          definitionIdentifier: stage.definitionIdentifier,
          publishedRevision: stage.definitionRevision,
          displayName: stage.displayName,
          description: stage.description,
          sequenceNumber: stage.sequenceNumber,
          definitionHash: stage.definitionHash,
        })),
      });
      return;
    }
    if (/\/stages\/[^/]+\/commands$/.test(path) && method === 'GET') {
      await json(route, []);
      return;
    }
    if (/\/stages\/[^/]+\/conversation\/messages$/.test(path) && method === 'GET') {
      await json(route, {
        sessionId: 'session-stage-analysis',
        generation: 0,
        items: [],
        nextBeforeMessageId: null,
      });
      return;
    }
    if (/\/stages\/[^/]+\/runs$/.test(path) && method === 'GET') {
      await json(route, { items: [], nextCursor: null });
      return;
    }
    if (path === `/api/workbenches/${WORKBENCH_ID}/runs` && method === 'GET') {
      await json(route, { items: [], nextCursor: null });
      return;
    }
    if (/\/stages\/[^/]+\/deliveries$/.test(path) && method === 'GET') {
      await json(route, {
        items: [candidate()],
        nextCursor: null,
        contextVersion: 0,
      });
      return;
    }
    if (path === `/api/workbenches/${WORKBENCH_ID}/handoffs` && method === 'POST') {
      state.handoffPosts += 1;
      options.onHandoff?.(request.headers(), request.postDataJSON());
      await json(route, {
        handoffId: 'handoff-e2e-1',
        targetRunId: 'run-design-e2e-1',
        artifactId: 'art-req-1',
        artifactRevision: 1,
        workbenchVersion: 6,
        replayed: false,
        status: 'SUBMITTED',
        failureCode: null,
      }, 202);
      return;
    }
    if (path === `/api/workbenches/${WORKBENCH_ID}/handoffs/handoff-e2e-1`
      && method === 'GET') {
      await json(route, {
        handoffId: 'handoff-e2e-1',
        targetRunId: 'run-design-e2e-1',
        artifactId: 'art-req-1',
        artifactRevision: 1,
        workbenchVersion: 6,
        replayed: true,
        status: 'SUBMITTED',
        failureCode: null,
      });
      return;
    }
    if (/\/artifacts\/[^/]+\/revisions\/\d+$/.test(path) && method === 'GET') {
      await json(route, {
        artifactId: 'art-req-1',
        revision: 1,
        contractId: 'requirements.v1',
        title: '登录需求 v1',
        summary: '覆盖超时重试',
        canonicalJson: READY_JSON,
        markdownProjection: '# 登录需求\n',
        contentHash: HASH,
        confirmedByOwnerId: OWNER_ID,
        confirmedByOwnerName: 'delivery-owner',
        confirmedAtEpochMillis: NOW,
      });
      return;
    }
    if (path.endsWith('/documents/tree') && method === 'GET') {
      await json(route, {
        repositoryKey: 'service-a',
        path: '',
        entries: [],
        truncated: false,
      });
      return;
    }
    if (path.endsWith('/documents/content') && method === 'GET') {
      await json(route, {
        reference: { repositoryKey: 'service-a', path: 'README.md' },
        content: '',
        contentVersion: HASH,
        mediaType: 'text/plain',
        size: 0,
        truncated: false,
        deleted: false,
      });
      return;
    }

    await json(route, { code: 'WORKBENCH_REQUEST_FAILED', message: 'safe failure' }, 404);
  });
  return state;
}

async function openDeliveryWorkbench(page: Page): Promise<void> {
  await page.goto(`/workbench.html?id=${WORKBENCH_ID}`);
  await expect(page.locator('.workbench-list-item.active'))
    .toContainText('Delivery Workbench');
  await expect(page.getByTestId('workbench-delivery-panel')).toBeVisible();
  await expect(page.getByTestId('workbench-delivery-confirm')).toBeVisible();
}

const viewports = [
  { name: 'desktop', width: 1440, height: 900 },
  { name: 'tablet', width: 834, height: 1112 },
  { name: 'phone', width: 390, height: 844 },
] as const;

for (const viewport of viewports) {
  test.describe(`T15 delivery @ ${viewport.name}`, () => {
    test.use({ viewport: { width: viewport.width, height: viewport.height } });

    test('shows long candidate content with reachable confirm and refresh', async ({
      page,
    }) => {
      await installDeliveryFixture(page);
      await openDeliveryWorkbench(page);

      const panel = page.getByTestId('workbench-delivery-panel');
      await expect(panel).toContainText('登录需求 v1');
      await expect(page.getByTestId('workbench-delivery-confirm'))
        .toContainText('确认并进入技术设计');
      await expect(page.getByTestId('workbench-delivery-confirm')).toBeEnabled();

      await page.getByTestId('workbench-delivery-refresh').click();
      await expect(page.getByTestId('workbench-delivery-panel')).toBeVisible();
      await expect(page.getByTestId('workbench-delivery-confirm')).toBeInViewport();
    });
  });
}

test('T15 confirm persists recovery and restores the same handoff after reload', async ({
  page,
}) => {
  const posts: Array<{ idempotencyKey: string | undefined; body: unknown }> = [];
  const state = await installDeliveryFixture(page, {
    onHandoff(headers, body) {
      posts.push({
        idempotencyKey: headers['idempotency-key'],
        body,
      });
    },
  });
  await openDeliveryWorkbench(page);
  await expect(page.getByTestId('workbench-delivery-confirm-meta'))
    .toContainText('技术设计');

  const postPromise = page.waitForResponse(response => (
    response.request().method() === 'POST'
    && new URL(response.url()).pathname
      === `/api/workbenches/${WORKBENCH_ID}/handoffs`
    && response.status() === 202
  ), { timeout: 10_000 });
  await page.getByTestId('workbench-delivery-confirm').click();
  await postPromise;
  await expect.poll(() => state.handoffPosts).toBe(1);
  expect(posts[0]?.idempotencyKey).toBeTruthy();
  expect(posts[0]?.body).toMatchObject({
    candidateId: 'cand-ready-1',
    targetStageInstanceIdentifier: 'stage-design',
    targetConversationGeneration: 1,
  });

  await expect.poll(async () => page.evaluate((workbenchId) => {
    const key = `workbench.delivery.handoff:${encodeURIComponent(workbenchId)}`;
    return sessionStorage.getItem(key);
  }, WORKBENCH_ID)).toContain('handoff-e2e-1');

  const handoffGet = page.waitForRequest(request => (
    request.method() === 'GET'
    && new URL(request.url()).pathname
      === `/api/workbenches/${WORKBENCH_ID}/handoffs/handoff-e2e-1`
  ), { timeout: 10_000 });
  await page.reload();
  await handoffGet;
  await expect(page.getByTestId('workbench-delivery-panel')).toBeVisible();
  const recovered = await page.evaluate((workbenchId) => {
    const key = `workbench.delivery.handoff:${encodeURIComponent(workbenchId)}`;
    return sessionStorage.getItem(key);
  }, WORKBENCH_ID);
  expect(recovered).toContain('handoff-e2e-1');
  expect(recovered).toContain('stage-design');
});
