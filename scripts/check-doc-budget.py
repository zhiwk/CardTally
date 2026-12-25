#!/usr/bin/env python3
"""Check reading budgets using only the Python 3 standard library."""

from pathlib import Path
import sys


ROOT = Path(__file__).resolve().parents[1]
# Repository-relative path or glob: (maximum lines, maximum bytes).
LIMITS = {
    "AGENTS.md": (120, 9000),
    "docs/index.md": (60, 6500),
    "docs/task/*.md": (200, 8000),
    "docs/collaboration/current-snapshot.md": (150, 10000),
    "docs/collaboration/task-entrypoints.md": (100, 6000),
    "docs/collaboration/document-rules.md": (60, 4000),
    "docs/collaboration/README.md": (60, 4000),
    "docs/collaboration/project-overview.md": (80, 5000),
    "README.md": (250, 18000),
    "DESIGN.md": (150, 7000),
    "docs/design/*.md": (200, 21000),
}


def main():
    errors = 0
    checked = 0
    for pattern, (max_lines, max_bytes) in LIMITS.items():
        paths = sorted(ROOT.glob(pattern))
        if not paths:
            print(f"ERROR {pattern}: 未找到文件", file=sys.stderr)
            errors += 1
        for path in paths:
            try:
                data = path.read_bytes()
            except OSError as exc:
                print(f"ERROR {path}: {exc}", file=sys.stderr)
                errors += 1
                continue
            checked += 1
            lines, size = len(data.splitlines()), len(data)
            over = lines > max_lines or size > max_bytes
            status = "ERROR 超限" if over else "OK"
            print(f"{status} {path.relative_to(ROOT)}: "
                  f"{lines}/{max_lines} 行，{size}/{max_bytes} 字节",
                  file=sys.stderr if over else sys.stdout)
            errors += int(over)
    print(f"{'FAIL' if errors else 'PASS'}: 检查 {checked} 个文件，{errors} 个错误")
    return int(errors > 0)


if __name__ == "__main__":
    sys.exit(main())
