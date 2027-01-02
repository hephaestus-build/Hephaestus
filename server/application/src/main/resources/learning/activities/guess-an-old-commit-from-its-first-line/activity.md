---
name: Guess an old commit from its first line
summary: Read the first lines of last month’s commits, guess what each one changed, and compare.
done-when: You compared five guesses with the commits, and wrote the first line of your next commit with what you learned.
minutes: 10
---

1. Run `git log --oneline --author="Your name"` and go back three or four weeks. Press `q` to leave the list.
2. Pick five commits. From the first line alone, write down what each one changed and why.
3. Open each one with `git show` and its number, and compare.
4. Where your guess was wrong, what was missing in the line: the place, the effect or the reason?
5. Write the first line of your next commit so that it has what you missed.

Leave the old commits as they are. Others may already build on them.

If you’re new to the project, leave out `--author` and guess the commits of the team.
You’ll learn what it worked on, too.
