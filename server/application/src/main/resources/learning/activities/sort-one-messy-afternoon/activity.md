---
name: Sort one messy afternoon
summary: The next time you’ve done several things at once, turn them into one commit each.
done-when: Each commit does one thing and has its test, and `git status` shows nothing that you forgot.
minutes: 20
---

1. Run `git status`. Write down the separate things that you did, and which files belong to each.
2. If something is already staged, look at it with `git diff --staged`. To take a file out again, use `git restore --staged` and its path. Your changes stay in the file.
3. Choose the thing that the others build on.
4. Run `git add -p`. Git shows one piece at a time. Say `y` to those of your first thing, and `n` to the rest.
5. Git leaves out new files there. Add each one by name, such as the new test.
6. Check with `git diff --staged`. Is only the first thing in there, and its test too?
7. Commit it, then do the same with the next thing.
8. At the end, run `git status` and the tests.

If two things sit in the same lines, keep them in one commit and name both.

Tomorrow, commit as soon as the first thing works. Then there’s nothing to sort.
