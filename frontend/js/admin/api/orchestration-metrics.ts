/**
 * Admin API client for orchestration observability metrics.
 *
 * @author zhourui
 * @since 2026-12-20
 */
import { fetchJson } from '../../api/client.js';
import {
  buildMetricsQueryParams,
  type OrchestrationMetricsFilter,
  type OrchestrationMetricsOverview,
} from '../../lib/orchestration-metrics.js';

export function fetchOrchestrationMetricsOverview(
  filter: OrchestrationMetricsFilter = {},
): Promise<OrchestrationMetricsOverview> {
  const qs = buildMetricsQueryParams(filter).toString();
  const url = qs
    ? `/api/metrics/orchestration/overview?${qs}`
    : '/api/metrics/orchestration/overview';
  return fetchJson<OrchestrationMetricsOverview>(url);
}
