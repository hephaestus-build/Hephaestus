---
name: Let Git find the commit
summary: For a problem that wasn’t there before, let Git lead you to the change that brought it.
done-when: You noted the commit that Git named, or the last good and bad ones, and you’re back on your branch.
minutes: 30
---

1. Choose something that worked once and doesn’t now. Find a quick check that works in old versions too. A test that you wrote today isn’t there yet.
2. Commit your own changes on your branch. They may hold the cause, so Git should search them too.
3. Run `git bisect start`, then `git bisect bad`.
4. Go to an older commit with `git checkout` and its number, and do your check. If it works there, run `git bisect good`. If not, go back further.
5. Now Git picks a commit in the middle. Do your check, and answer with `git bisect good` or `git bisect bad`.
6. Repeat until Git names a commit, and write down its number. If your time is up, run `git bisect log`, and write down the last good and the last bad number.
7. Run `git bisect reset` to go back to your branch.
8. If Git named one commit, run `git show` followed by its number. Which line could cause the problem?

If a commit doesn’t build, run `git bisect skip`.
Git may then name several commits at the end. Write down which ones you still have to check.
