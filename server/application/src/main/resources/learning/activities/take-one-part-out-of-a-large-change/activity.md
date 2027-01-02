---
name: Take one part out of a large change
summary: Find the part of your open change that could go first, and give it a branch of its own.
done-when: One part is on its own branch, its diff shows nothing else, and its tests pass. Or you wrote down why no part can go alone.
minutes: 30
---

1. Commit your work on its branch. List the changed files, and write next to each why it’s in there.
2. Put the files with the same reason together. Each group is a candidate.
3. For each group, ask: could this be merged today, without the others? A rename or a cleanup often can.
4. Start from the newest main branch. If yours is called `main`:

   ```sh
   git fetch
   git switch --no-track -c first-part origin/main
   ```

5. Bring over only the edits you need, file by file: `git restore -p --source=my-branch -- path/to/file`. Say `n` to a piece that would undo newer work of others.
6. Is a whole file new? Run `git ls-files -- path/to/file` first. If Git prints nothing and you need all of it, use the command from step 5 without `-p`.
7. Add the files by name, and read `git diff --staged`. Is anything in there that belongs to the rest?
8. Run the tests and commit.

When you ask for the reviews, link the two and say which one comes first.

If no group can go alone, the change may be one thing after all.
Then write down the reason and the order in which to read it, for your reviewer.
