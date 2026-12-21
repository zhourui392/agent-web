/**
 * Pure unified diff parser, view types, and byte-size formatting helpers for
 * delegation worktree diff inspection and artifact previews.
 *
 * @author zhourui
 * @since 2026-12-20
 */

export interface DelegationDiffView {
  repoRelPath: string;
  diffText: string;
  truncated: boolean;
  changedFiles: string[];
}

export interface ArtifactPreviewView {
  path: string;
  source: 'WORKTREE' | 'WORKSPACE';
  delegationId: string | null;
  content: string;
  truncated: boolean;
  binary: boolean;
  sizeBytes: number;
}

export type DiffLineKind = 'meta' | 'hunk' | 'add' | 'del' | 'context';

export interface DiffLine {
  kind: DiffLineKind;
  oldLine: number | null;
  newLine: number | null;
  text: string;
}

export interface ParsedDiffFile {
  path: string;
  additions: number;
  deletions: number;
  lines: DiffLine[];
}

const DIFF_GIT_PREFIX = 'diff --git ';
const HUNK_HEADER_RE = /^@@\s+-(\d+)(?:,\d+)?\s+\+(\d+)(?:,\d+)?\s+@@/;

export function parseUnifiedDiff(diffText: string | null | undefined): ParsedDiffFile[] {
  if (!diffText || !diffText.trim()) {
    return [];
  }
  const files: ParsedDiffFile[] = [];
  let current: ParsedDiffFile | null = null;
  let oldCursor = 0;
  let newCursor = 0;

  for (const rawLine of diffText.split(/\r?\n/)) {
    if (rawLine.startsWith(DIFF_GIT_PREFIX)) {
      if (current) files.push(current);
      current = {
        path: extractDiffPath(rawLine),
        additions: 0,
        deletions: 0,
        lines: [{ kind: 'meta', oldLine: null, newLine: null, text: rawLine }],
      };
      oldCursor = 0;
      newCursor = 0;
      continue;
    }
    if (!current) {
      current = { path: 'diff', additions: 0, deletions: 0, lines: [] };
    }
    const hunkMatch = rawLine.match(HUNK_HEADER_RE);
    if (hunkMatch) {
      oldCursor = Number(hunkMatch[1]);
      newCursor = Number(hunkMatch[2]);
      current.lines.push({ kind: 'hunk', oldLine: null, newLine: null, text: rawLine });
      continue;
    }
    if (isMetaLine(rawLine, oldCursor, newCursor)) {
      current.lines.push({ kind: 'meta', oldLine: null, newLine: null, text: rawLine });
      continue;
    }
    if (rawLine.startsWith('+')) {
      current.additions += 1;
      current.lines.push({ kind: 'add', oldLine: null, newLine: newCursor, text: rawLine });
      newCursor += 1;
    } else if (rawLine.startsWith('-')) {
      current.deletions += 1;
      current.lines.push({ kind: 'del', oldLine: oldCursor, newLine: null, text: rawLine });
      oldCursor += 1;
    } else {
      current.lines.push({ kind: 'context', oldLine: oldCursor, newLine: newCursor, text: rawLine });
      oldCursor += 1;
      newCursor += 1;
    }
  }
  if (current) files.push(current);
  return files;
}

export function formatByteSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '0 B';
  if (bytes < 1024) return `${Math.trunc(bytes)} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function extractDiffPath(header: string): string {
  const match = header.match(/^diff --git a\/(.+?) b\/(.+)$/);
  if (match) return match[2];
  return header.slice(DIFF_GIT_PREFIX.length).trim() || 'file';
}

function isMetaLine(line: string, oldCursor: number, newCursor: number): boolean {
  if (line.startsWith('index ') || line.startsWith('--- ') || line.startsWith('+++ ')) {
    return true;
  }
  if (oldCursor === 0 && newCursor === 0) {
    return line.startsWith('new file')
      || line.startsWith('deleted file')
      || line.startsWith('similarity ')
      || line.startsWith('rename ')
      || line.startsWith('Binary files ');
  }
  return line.startsWith('\\ No newline');
}
