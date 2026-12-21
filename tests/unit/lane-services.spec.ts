/**
 * Unit tests for admin Lane Services validation, services.json import preview,
 * active Lane helpers, and AdminShell navigation wiring (T22).
 *
 * @author alex
 * @since 2026-12-20
 */
import { readFile } from 'node:fs/promises';
import { describe, expect, it } from 'vitest';
import {
  canReleaseLane,
  computeOffsetPort,
  createEmptyServiceDraft,
  detectPortBaseModuloCollisions,
  formatAllocatedPorts,
  isActiveLaneStatus,
  laneStatusMeta,
  parseServicesJsonPreview,
  serviceProfileToDraft,
  validateServiceDraft,
  type LaneServiceProfileView,
} from '../../frontend/js/lib/lane-services';

async function readSource(relativePath: string): Promise<string> {
  return readFile(new URL(`../../${relativePath}`, import.meta.url), 'utf8');
}

describe('lane-services', () => {
  it('validates service profile drafts and rejects invalid repoPath or JSON', () => {
    const empty = createEmptyServiceDraft();
    expect(validateServiceDraft(empty).valid).toBe(false);

    const relPath = validateServiceDraft({
      ...empty,
      serviceId: 'svc-a',
      displayName: 'Service A',
      repoPath: 'relative/path',
      baseBranch: 'master',
    });
    expect(relPath.valid).toBe(false);
    expect(relPath.errors.repoPath).toBeTruthy();

    const badJson = validateServiceDraft({
      ...empty,
      serviceId: 'svc-a',
      displayName: 'Service A',
      repoPath: '/repos/svc-a',
      baseBranch: 'master',
      envTemplatesText: '{bad json',
    });
    expect(badJson.valid).toBe(false);
    expect(badJson.errors.envTemplatesText).toBeTruthy();

    const valid = validateServiceDraft({
      ...empty,
      serviceId: 'svc-a',
      displayName: 'Service A',
      kind: 'java',
      repoPath: '/repos/svc-a',
      baseBranch: 'master',
      portBase: 9200,
      envFile: '.env.local',
      envTemplatesText: '{"VITE_TAG":"{tag}"}',
      shellEnvTemplatesText: '{"SERVER_PORT":"{port}"}',
      l0ChecksText: 'mvn -B test\nnpm run lint',
      l1ChecksText: '',
      l2ChecksText: 'npm run e2e',
      sharedEnvKey: 'bj-vv-test',
    });
    expect(valid.valid).toBe(true);
    expect(valid.request).toEqual({
      serviceId: 'svc-a',
      displayName: 'Service A',
      kind: 'java',
      repoPath: '/repos/svc-a',
      baseBranch: 'master',
      portBase: 9200,
      envFile: '.env.local',
      envTemplates: { VITE_TAG: '{tag}' },
      shellEnvTemplates: { SERVER_PORT: '{port}' },
      l0Checks: ['mvn -B test', 'npm run lint'],
      l1Checks: [],
      l2Checks: ['npm run e2e'],
      sharedEnvKey: 'bj-vv-test',
      enabled: true,
    });
  });

  it('converts persisted service profile to editable draft cleanly', () => {
    const profile: LaneServiceProfileView = {
      serviceId: 'vv-order',
      displayName: 'Order Service',
      kind: 'java',
      repoPath: '/workspace/vv-order',
      baseBranch: 'main',
      portBase: 9102,
      envFile: '.env.local',
      envTemplates: { TAG: '{tag}' },
      shellEnvTemplates: { PORT: '{port}' },
      l0Checks: ['mvn test'],
      l1Checks: [],
      l2Checks: [],
      sharedEnvKey: null,
      enabled: true,
    };
    const draft = serviceProfileToDraft(profile);
    expect(draft.serviceId).toBe('vv-order');
    expect(draft.portBase).toBe(9102);
    expect(draft.l0ChecksText).toBe('mvn test');
    expect(JSON.parse(draft.envTemplatesText)).toEqual({ TAG: '{tag}' });
  });

  it('computes slot port offset and detects portBase % 10 collisions', () => {
    expect(computeOffsetPort(9202, 1)).toBe(9212);
    expect(computeOffsetPort(9202, 3)).toBe(9232);
    expect(computeOffsetPort(null, 2)).toBeNull();

    const warnings = detectPortBaseModuloCollisions([
      { serviceId: 'svc-a', portBase: 9202, enabled: true },
      { serviceId: 'svc-b', portBase: 9302, enabled: true },
      { serviceId: 'svc-c', portBase: 9402, enabled: false },
    ]);
    expect(warnings).toHaveLength(1);
    expect(warnings[0]).toContain('svc-a');
    expect(warnings[0]).toContain('svc-b');
    expect(warnings[0]).not.toContain('svc-c');
  });

  it('previews services.json imports and reports missing port refs and invalid payloads', () => {
    expect(parseServicesJsonPreview('{invalid').valid).toBe(false);

    const preview = parseServicesJsonPreview(JSON.stringify({
      services: [
        {
          id: 'vv-api',
          name: 'API',
          kind: 'java',
          repo_path: '/repos/vv-api',
          base_branch: 'master',
          port_base: 9201,
          env_templates: { API_PORT: '{port}' },
        },
        {
          id: 'vv-web',
          name: 'Web',
          kind: 'frontend',
          repo_path: '/repos/vv-web',
          base_branch: 'master',
          port_base: 3001,
          env_templates: {
            VITE_API_PORT: '{port:vv-api}',
            VITE_MISSING: '{port:ghost-service}',
          },
        },
      ],
    }));

    expect(preview.valid).toBe(true);
    expect(preview.entries).toHaveLength(2);
    expect(preview.warnings.some((w) => w.includes('ghost-service'))).toBe(true);
    expect(preview.warnings.some((w) => w.includes('vv-api') && w.includes('vv-web'))).toBe(true);
  });

  it('handles active lane status metadata, port formatting, and release guards', () => {
    expect(isActiveLaneStatus('PROVISIONING')).toBe(true);
    expect(isActiveLaneStatus('ACTIVE')).toBe(true);
    expect(isActiveLaneStatus('RELEASED')).toBe(false);
    expect(isActiveLaneStatus('FAILED_ROLLBACK')).toBe(false);
    expect(laneStatusMeta('ACTIVE').tone).toBe('success');
    expect(laneStatusMeta('FAILED_ROLLBACK').tone).toBe('danger');

    expect(formatAllocatedPorts({ 'svc-b': 9212, 'svc-a': 8010 })).toEqual([
      { serviceId: 'svc-a', port: 8010 },
      { serviceId: 'svc-b', port: 9212 },
    ]);

    expect(canReleaseLane('ACTIVE', false)).toBe(true);
    expect(canReleaseLane('RELEASED', true)).toBe(false);
    expect(canReleaseLane('PROVISIONING', false)).toBe(false);
    expect(canReleaseLane('PROVISIONING', true)).toBe(true);
  });

  it('wires admin lane-services MPA cleanly without leaking retired workflow nav', async () => {
    const [html, entry, page, shell] = await Promise.all([
      readSource('frontend/admin/lane-services.html'),
      readSource('frontend/js/admin/pages/lane-services.js'),
      readSource('frontend/js/admin/pages/LaneServices.vue'),
      readSource('frontend/js/admin/AdminShell.vue'),
    ]);

    expect(html).toContain('/js/admin/pages/lane-services.js');
    expect(entry).toContain("import Page from './LaneServices.vue'");
    expect(page).toContain('<admin-shell active="lane-services"');
    expect(page).toContain('data-test="lane-service-dialog"');
    expect(page).toContain('data-test="lane-service-import-dialog"');
    expect(page).toContain('data-test="active-lanes-table"');
    expect(shell).toContain('index="lane-services"');
    expect(shell).not.toContain('workflows');
    expect(shell).not.toContain('工作流');
  });
});
