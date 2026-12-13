"""Builds the Marketplace custom page marketplace/custom-pages/user-guide.md from the in-IDE guide.

The page is the guide without its title, contents list and version history; links that only work inside the IDE
(handoff:...) become bold text or go away, in-page anchors (#...) become italic.

Usage (from the repo root): python3 marketplace/make-user-guide.py
"""
import re
import sys
from pathlib import Path

root = Path(__file__).resolve().parent.parent
src = Path(sys.argv[1]) if len(sys.argv) > 1 else root / "src/main/resources/guide/guide.md"
dst = Path(sys.argv[2]) if len(sys.argv) > 2 else root / "marketplace/custom-pages/user-guide.md"

s = src.read_text()
s = re.sub(r'^# Handoff for Claude Code: User Guide\n\n', '', s)
s = re.sub(r'\*\*Contents\*\*\n\n(?:\d+\. .*\n)+\n', '', s)  # no (?s): it would eat up to the end
s = re.sub(r'\n## Version history\n[\s\S]*$', '\n', s)
s = re.sub(r' ?\[[^\]]*\]\(handoff:mcp-settings\)', '', s)
s = s.replace(' ([copy it](handoff:copy-snippet))', '').replace('([open it](handoff:update-claude-md); also in', '(in')
s = re.sub(r'\[([^\]]+)\]\(handoff:[^)]*\)', lambda m: m.group(1) if m.group(1).startswith('**') else '**' + m.group(1) + '**', s)
s = re.sub(r'\[([^\]]+)\]\(#[^)]*\)', r'*\1*', s)
s = re.sub(r'<!-- snippet:[^>]*-->\n?', '', s)
s = s.replace('Opens this guide.', 'Opens this guide in the IDE.')
dst.write_text(s)

left = re.findall(r'\]\((?:handoff:|#)[^)]*\)', s)
if left:
    sys.exit(f"Links left that only work in the IDE: {left}")
print(f"Wrote {dst.relative_to(root)}")
