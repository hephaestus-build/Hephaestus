---
name: Leave the code clean and comment the why
summary: Before you share code, remove what you only needed while working, and comment the reasons that the code can’t show.
---

## Why it helps

Readers take everything in the code seriously.
An old block in a comment makes them wonder whether it’s still needed. A forgotten `print` looks like it has a purpose.

A good comment does the opposite and answers a question before it comes up.
Code says what happens. Only you can say why it’s done in this odd way.

## How to do it

1. Read your own change once as if it came from someone else.
2. Delete code you commented out. Git still has it.
3. Remove debug output, breakpoints and notes to yourself.
4. Where the code would surprise a reader, write the reason. It may be a limit, a decision or a bug in a library.
5. Delete comments that repeat the line below them. Often a better name does the job.
6. If something is left to do, open an issue and name it in the comment.

## An example

**Repeats the code**

```ts
// sleep for 250 ms
await sleep(250);
// await sleep(1000);
```

**Gives the reason**

```ts
// The API allows 5 requests per second. This stays just under it.
await sleep(250);
```

Without the reason, someone will delete the pause to make things faster, and run into the limit.
With it, they know what the number depends on and when they may change it.

## When it fits

Use it before you ask for a review, and whenever you return to code you wrote.

A comment that explains how to call a function helps people who never read its body. Keep those.
Text that other tools need, such as a license header, stays as well.

## Learn more

- [What to look for in a code review](https://google.github.io/eng-practices/review/reviewer/looking-for.html#comments), Google. Comments should mostly explain why code exists.
- [Comments and docstrings](https://google.github.io/styleguide/pyguide.html#38-comments-and-docstrings), Google Python Style Guide. Where comments help, with examples.
