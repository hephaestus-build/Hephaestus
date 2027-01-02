---
name: Question the file you never opened
summary: Before your next commit, look for files that you didn’t write, and decide where each of them belongs.
done-when: For each file in the commit, you know who or what wrote it, and why it’s there.
minutes: 10
---

1. Run `git status` before you add anything.
2. Mark each file that you didn’t change yourself. Which tool or editor did?
3. Ask Git whether the project tracks it: `git ls-files` followed by the path. If Git prints the path, it does.
4. Decide:
   - Tracked, and your change is the reason, such as a lockfile after a new package: commit it with your change.
   - Tracked, and you can’t explain the difference: leave it out until you can.
   - Not tracked, and a tool makes it again on every computer: suggest a line for the project’s `.gitignore`.
   - Only about your own computer or editor: add it to `.git/info/exclude`. That file stays with you.
5. Look for passwords and keys. Leave them out. If one was committed before, replace it and tell your team.
6. Add the files by name, and not with `git add .`.

If you’re not sure whether the team wants a file, look at how it treats similar ones, or ask in the review.
