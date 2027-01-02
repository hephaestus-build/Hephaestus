---
name: Predict before you run
summary: Say what a piece of unfamiliar code will do with one input, then let the computer tell you whether you were right.
done-when: You predicted the result for an input that isn’t the simplest one, and can explain each step on the way.
minutes: 20
---

1. Take a function that you need for your work and didn’t write. A change that you’re reviewing works too.
2. Read its name and what goes in. Cover the rest, and guess what it does.
3. Choose one real input. Follow it line by line, and write down each value that changes.
4. Write down the result that you expect.
5. Run it, with a test or a debugger. Did you get what you wrote?
6. If not, find the first value that differs from your notes. Was it the input, something stored earlier, or the rule you expected?
7. Do it again with an input that takes another branch.

A difference can also be a bug.

If the function is too long, follow only the part that touches the value you care about.

When you’ve understood it, tell someone what it does in two sentences, or write them above the function.
