/**
 * Unit tests for unified diff parsing and byte size formatting helpers.
 *
 * @author zhourui
 * @since 2026-12-20
 */
import { describe, expect, it } from 'vitest';
import { formatByteSize, parseUnifiedDiff } from '../../frontend/js/lib/delegation-diff';

describe('delegation-diff', () => {
  it('parses multi-file unified diff with line numbers and counts', () => {
    const sample = [
      'diff --git a/src/a.ts b/src/a.ts',
      'index 111..222 100644',
      '--- a/src/a.ts',
      '+++ b/src/a.ts',
      '@@ -1,3 +1,3 @@',
      ' const a = 1;',
      '-const b = 2;',
      '+const b = 3;',
      ' export { a, b };',
      'diff --git a/src/b.ts b/src/b.ts',
      'new file mode 100644',
      '--- /dev/null',
      '+++ b/src/b.ts',
      '@@ -0,0 +1,1 @@',
      '+export const x = 42;',
    ].join('\n');

    const files = parseUnifiedDiff(sample);
    expect(files).toHaveLength(2);
    expect(files[0].path).toBe('src/a.ts');
    expect(files[0].additions).toBe(1);
    expect(files[0].deletions).toBe(1);
    const delLine = files[0].lines.find((line) => line.kind === 'del');
    const addLine = files[0].lines.find((line) => line.kind === 'add');
    expect(delLine?.oldLine).toBe(2);
    expect(delLine?.newLine).toBeNull();
    expect(addLine?.oldLine).toBeNull();
    expect(addLine?.newLine).toBe(2);

    expect(files[1].path).toBe('src/b.ts');
    expect(files[1].additions).toBe(1);
    expect(files[1].deletions).toBe(0);
    expect(parseUnifiedDiff('')).toEqual([]);
  });

  it('formats byte sizes readably', () => {
    expect(formatByteSize(512)).toBe('512 B');
    expect(formatByteSize(2048)).toBe('2.0 KB');
    expect(formatByteSize(2 * 1024 * 1024)).toBe('2.00 MB');
  });
});
