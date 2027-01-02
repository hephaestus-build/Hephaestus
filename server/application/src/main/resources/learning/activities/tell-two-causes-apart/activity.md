---
name: Tell two causes apart
summary: Write down two causes that could explain a bug, and find one check that gives a different result for each.
done-when: After one check, you can say which cause is out, or why the check couldn’t tell.
minutes: 15
---

1. Choose a bug that you can repeat.
2. Write down two causes that would both explain it. “The list arrives empty” and “the page filters everything out” is such a pair.
3. Think of one check, such as a log line, a debugger stop or another input. What would you see with the first cause, and what with the second?
4. If you’d see the same with both, choose another check.
5. Write down what you expect, then do the check.
6. Cross out the cause that doesn’t fit what you saw.

If neither fits, that’s news as well. Write down what you saw, and think of a third cause.

Wait with the repair until you’ve checked your guess. A change made on a guess can hide the bug.
