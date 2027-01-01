---
name: Record significant decisions and the rationale
summary: When a change decides something that’s hard to undo, write down the need or the limit that led to it.
---

## Why it helps

You see a decision in the code. You don’t see what forced it.
Whoever maintains it later has two bad choices: leave it alone forever, or change it and find out why it was there.

One sentence gives them a third.
They can check whether the reason still holds.

## How to do it

1. Notice the moment. You’re choosing how to store data, what others can call, or how people sign in.
2. Write down what you chose and what made you choose it: a need, a limit, a cost.
3. Put it where people will look: in the description, or in a short decision record in the repository.
4. If you already see a downside, say so.

## An example

**Describes the code**

> Add `EventQueue`. Orders are now sent through it.

**Explains the decision**

> Add `EventQueue` between orders and email.
> When the email service was slow, customers waited at the checkout. Now the order goes through at once.
> The price: an email can arrive a minute later.

Next year, someone asks whether the queue is still needed.
The first text can’t help them.
The second tells them what to measure: does a slow email service still hold up the checkout without it?

## When it fits

Use it for choices that others will build on and that would take real work to reverse.

A new button, a helper or a renamed variable needs no record.
If you’re unsure, think of a new teammate. Would they ask “why on earth did they do it this way?”

## Learn more

- [Documenting architecture decisions](https://www.cognitect.com/blog/2011/11/15/documenting-architecture-decisions), Michael Nygard, 2011. A short format for such a record.
- [Architecture decision record](https://learn.microsoft.com/en-us/azure/well-architected/architect-role/architecture-decision-record), Microsoft. What to put into a record, and when.
