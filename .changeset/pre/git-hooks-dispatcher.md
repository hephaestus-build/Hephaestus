---
---

No release note: contributors only. Git hooks now start from a dispatcher that `pnpm install` writes into the clone's common hooks directory, and the install no longer sets `core.hooksPath`. A tool that rewrites that setting to one checkout, as Claude Code does for its agent worktrees, can no longer make every worktree run another checkout's hooks. Run `pnpm install --frozen-lockfile` in a worktree that has this change to switch. An install in a worktree that has not been rebased sets the old path again; the next install in a rebased worktree switches back. If your clone has another tool's hook file in its common hooks directory, the install keeps the old path and names the file, so that file does not start running in every worktree.
