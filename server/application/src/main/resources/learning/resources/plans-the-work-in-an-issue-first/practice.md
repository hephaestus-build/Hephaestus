---
name: Record the plan before the first commit
summary: Before you start to build, write in an issue what you want to change and why, and give others a chance to react.
---

## Why it helps

Changing a plan is quick. Changing finished code takes much longer, and it hurts.
Once you’ve built something, it’s also harder to hear that it isn’t needed.

A few sentences in the open are often enough.
Someone may already be working on it, or may know why the last attempt failed.

## How to do it

1. Open an issue before your first commit. Write what should be different at the end and why.
2. Add how you’d do it in a few sentences, if there’s more than one way.
3. Say what you’re unsure about. That’s where others can help most.
4. For bigger work, wait for an answer before you start. For smaller work, just begin.
5. When the plan changes on the way, write it down there.

## An example

**Written afterwards**

> **Cache exchange rates**
>
> Done in #88.

**Written before**

> **Cache exchange rates**
>
> Each page asks the bank for today’s rates, and that takes two seconds.
> I’d keep them for an hour in memory. Is an hour all right for the invoices?

The first issue only completes the paperwork.
The second gets a reply that changes the work: invoices need the rate from when the order came in.
It came before there was any code to throw away.

## When it fits

Use it when the work takes more than a few hours or affects other people.

A small fix can go straight into a pull request or merge request, with its reason in the description.
If you need to try something to understand it, do that first. Then write the plan with what you learned.

## Learn more

- [How to contribute to open source](https://opensource.guide/how-to-contribute/), GitHub. Why to ask before you start on something large.
- [Creating a branch to work on an issue](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/creating-a-branch-for-an-issue), GitHub Docs. How to go from the issue straight to the work.
