---
name: Write review comments the author can act on
summary: In a review comment, say what goes wrong, when it happens and what would help.
---

## Why it helps

While you review, you have the code, your concern and its reason in your head.
The author gets only the words you write.
After “This looks off” they have to ask you, or guess and change the wrong thing.

A comment that carries its reason can be acted on right away.
The author can fix the code, or show you why it’s fine.
Either way, they also learn something for their next change.

## How to do it

1. Comment on the line you mean. In a general comment, name the file or function.
2. Say what happens and when: which input, which state, or which reader runs into trouble.
3. Say what would help. If you don’t know a fix, describe the problem and leave the solution to the author.
4. If you’re not sure, ask a question they can answer, such as “Can `items` be empty here?”
5. Mark what is only an idea, for example with “Optional:”. Then the author knows what matters most to you.

## An example

A reviewer sees this line in a change: `return items.get(0);`

**Hard to act on**

> Fix this.

**Easy to act on**

> `items` is empty for a new account, so `get(0)` throws. Could we return an `Optional` here?

The first comment tells the author that you dislike the line, and nothing else.
The second names the case, what goes wrong and a way out.
The author can now test your claim, take your idea, or find a better one.

## When it fits

Use it whenever you ask for a change, name a problem or have a doubt.

Some situations call for something else:

- An approval or a thank-you needs no instructions. Praise helps more when you say what you liked.
- If the same point comes up in many places, explain it once and list the places.
- If you doubt the whole approach, talk about that first. Comments on single lines can wait.

## Learn more

- [How to write code review comments](https://google.github.io/eng-practices/review/reviewer/comments.html), Google. How to explain your reasons, and when to leave the solution to the author.
- [Characteristics of useful code reviews](https://doi.org/10.1109/MSR.2015.21), Bosu, Greiler and Bird, 2015. A study of 1.5 million review comments in five Microsoft projects. The more files a change had, the smaller the share of useful comments.
