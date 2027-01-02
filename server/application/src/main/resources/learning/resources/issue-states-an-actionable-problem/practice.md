---
name: State a problem a maintainer can act on
summary: In an issue, say what happens and what you expected, or what you’d like to be possible, so that someone can start with it.
---

## Why it helps

The person who picks up your issue wasn’t there when you saw the problem.
With “Upload is broken” they have to ask, wait and ask again before any work begins.
With the facts in the issue, they can start, even when you’re not around.

It also helps people find it.
Someone with the same problem will search for the words they see on the screen.

## How to do it

For a bug:

1. Put what goes wrong in the title: “Uploading an empty file shows a server error”.
2. Say what you did, step by step, what happened and what you expected.
3. Add what you have: the exact error, a stack trace, the version, a screenshot.
4. Keep your guess about the cause separate. It can help, and it can be wrong.

For a wish:

1. Say who needs it and what they can’t do today.
2. Describe what should be possible. Leave the solution open, unless it’s already decided.

## An example

**Needs a conversation first**

> **Upload broken**
>
> It doesn’t work.

**Ready to start**

> **Uploading an empty file shows a server error**
>
> 1. Open any project and choose “Upload”.
> 2. Pick a file with 0 bytes.
>
> The page shows “500 Internal Server Error”.
> I expected a message that the file is empty.

With the second issue, a maintainer can see the problem on their own screen within a minute.
They also know what to aim for, because it says what you expected.

## When it fits

Use it for every issue that asks somebody to fix or build something.

If you can’t repeat a bug, report it anyway and say so. A stack trace can be enough to start.
For a question or an open discussion, you don’t need this form.

## Learn more

- [Bug writing guidelines](https://bugzilla.mozilla.org/page.cgi?id=bug-writing.html), Mozilla. How to write a title and steps that others can follow.
- [What makes a good bug report?](https://doi.org/10.1109/TSE.2010.63), Zimmermann and others, 2010. Developers found steps to reproduce, stack traces and test cases most helpful.
