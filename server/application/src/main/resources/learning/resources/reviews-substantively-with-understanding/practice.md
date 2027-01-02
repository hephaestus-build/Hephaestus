---
name: Look at the riskiest part first
summary: In a review, find the part that would hurt most if it were wrong, check it, and say what you checked.
---

## Why it helps

Your attention is limited.
Spent on names and spacing, it may be gone when you reach the line that decides who may delete a user.

Saying what you checked helps the others.
The author knows that somebody looked at the scary part. A second reviewer can look somewhere else.

## How to do it

1. Read the description, then look through the whole change before you comment.
2. Ask where a mistake would hurt. Think of access, money, stored data, and things that happen at the same time.
3. Start there. Follow one real case through the code, then one that should fail.
4. Write down what you found, also when it’s fine: “I checked that only owners can delete.”
5. Say what you didn’t check, or where somebody else knows more.

## An example

A change adds a button that deletes users.

**Says little**

> LGTM

**Says what it rests on**

> Looks good. I checked who can delete: `requireAdmin` runs before the handler, and there’s a test for a normal member.
> I didn’t look closely at the styling.

“LGTM” may come after an hour of reading or after ten seconds.
The second approval shows what it’s based on, in two lines.
If `requireAdmin` ever changes, someone can find this reasoning again.

## When it fits

Use it when a change could do harm or is hard to undo.
For a small, harmless change, a plain approval is fine.

If the risky part is beyond what you know, say so and ask for a second reader.
That’s a useful review.

## Learn more

- [Navigating a CL in review](https://google.github.io/eng-practices/review/reviewer/navigate.html), Google. An order for reading a change: the whole first, then its main part.
- [Expectations, outcomes, and challenges of modern code review](https://doi.org/10.1109/ICSE.2013.6606617), Bacchelli and Bird, 2013. At Microsoft, understanding the change was the key part of a review.
