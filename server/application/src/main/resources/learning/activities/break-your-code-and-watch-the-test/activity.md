---
name: Break your code and watch the test
summary: Make your code wrong on purpose for a minute and see whether your test notices.
done-when: Your test failed while the code was wrong, or you know which input or check it still needs.
minutes: 10
---

1. Pick a test that you added or changed in your current work. Run it and see it pass.
2. Find the line that the test is there for. Say out loud what will happen to the test if that line is wrong.
3. Make the line wrong: turn `<` into `<=`, remove a condition, or return an empty list.
4. Run the test again. Were you right?
5. If it still passes, does your break change the result for this input at all? If not, choose an input for which it does.
6. If it does, look at what the test checks. Make it check that result, and run it again.
7. Undo your break and run the test one last time.

Do it again with your next test, and choose a different kind of break.
