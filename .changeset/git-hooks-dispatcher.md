---
---

No release note: contributors only. Git hooks now start from a dispatcher that `pnpm install` writes into the clone's common hooks directory, and the install no longer sets `core.hooksPath`. A tool that rewrites that setting to one checkout, as Claude Code does for its agent worktrees, can no longer make every worktree run another checkout's hooks. Run `pnpm install --frozen-lockfile` once in any worktree to switch.
