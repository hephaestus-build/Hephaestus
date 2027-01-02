---
name: Factor out duplication instead of copy-pasting
summary: Keep each rule of your program in one place, so that a change to the rule is one change.
---

## Why it helps

A copy works fine on the day you make it.
Then the tax rate changes, somebody updates the checkout and doesn’t know about the invoice.
Now the program gives two answers to one question.

With the rule in one place, there’s nothing to forget.
It also gets a name, and the name explains the code that uses it.

## How to do it

1. When you’re about to paste, ask whether both places follow the same rule.
2. If they do, move it into a function, a constant or a table, and name it after the rule.
3. Pass in what differs.
4. Let all the places use it, also the one you copied from.
5. Search for more copies. Look in the tests, the queries and the other app too.

## An example

**The rule lives twice**

```ts
// checkout.ts
const tax = Math.round(sum * 0.19);
// invoice.ts
const tax = Math.floor(sum * 0.19);
```

**The rule lives once**

```ts
// tax.ts
export const taxOf = (sum: number) => Math.round(sum * 0.19);
```

Look closely: the two copies already round in different ways.
Some customers see one price in the shop and another on the invoice.
Nobody decided that. It happened because there were two places to edit.

## When it fits

Use it when two pieces of code would have to change together.

Code that only looks alike can stay apart.
A limit of 20 for a name and a limit of 20 for a page have nothing to do with each other.
If a shared function grows a switch for every caller, split it again. A little repetition is cheaper than a wrong connection.

## Learn more

- [Avoiding repetition](https://martinfowler.com/ieeeSoftware/repetition.pdf), Martin Fowler, 2001. How to separate what’s the same from what differs.
- [The wrong abstraction](https://sandimetz.com/blog/2016/1/20/the-wrong-abstraction), Sandi Metz, 2016. What to do when shared code no longer fits.
- [Do code clones matter?](https://arxiv.org/abs/1701.05472), Juergens and others, 2009. In five systems, about every second or third unintended difference between copies led to a fault.
