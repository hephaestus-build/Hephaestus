---
name: Ask questions a teammate can answer
summary: When you ask for help, say what you want to do, what you tried and what happened, so one reply can be enough.
---

## Why it helps

The person who can help you is often in the middle of something else.
If they first have to ask what you mean, you both wait for the next free moment.
With the facts in front of them, they can start with the answer.

Writing it down helps you too.
Sometimes you find the answer while you explain the problem.

## How to do it

1. Start with your goal, and not only the step where you’re stuck. There may be an easier way to get there.
2. Say what you did and what happened. Copy the exact error as text, so others can search for it.
3. If it isn’t obvious, say what you expected instead.
4. Mention what you already tried. It saves your teammate from suggesting it.
5. End with the question you want answered.

Share the few lines of code or log that matter, and leave the rest out.
Check them for passwords and tokens first.

## An example

**Starts a guessing game**

> The deploy is broken again. Any ideas?

**Gets an answer**

> I’m trying to deploy `main` to staging. The job stops after 10 minutes with `timed out waiting for the condition`.
> Yesterday the same commit went through, and a retry today failed the same way.
> Which setting controls this timeout?

To answer the first message, a teammate has to ask which deploy, what happened and what you tried.
The second one already says so, in four sentences.
Even someone who doesn’t know the setting can see where to look next.

## When it fits

Use it when somebody would need background to help you: a problem, a decision or code they haven’t seen.

Keep it short when you share the background already. “Is the demo at 10?” is a complete question.
If something urgent is broken, say so right away and add the details as you find them.

## Learn more

- [How do I ask a good question?](https://stackoverflow.com/help/how-to-ask), Stack Overflow. How to introduce a problem and how much code to share.
- [How to report bugs effectively](https://www.chiark.greenend.org.uk/~sgtatham/bugs.html), Simon Tatham, 1999. Why “it doesn’t work” helps nobody, and what to write instead.
