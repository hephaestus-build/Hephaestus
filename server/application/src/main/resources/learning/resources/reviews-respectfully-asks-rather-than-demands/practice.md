---
name: Comment on the code, not the person
summary: In a review, talk about what the code does and give your reason, and leave the author’s ability and effort out of it.
---

## Why it helps

Your teammate put time and thought into this change.
A remark about them lands first, and then it’s hard to hear the point about the code.
They may defend themselves, or stop asking for reviews.

The same point about the code is easy to take.
It can be tested, answered and fixed, and you can both be curious about it.

## How to do it

1. Make the code the subject: “This runs twice”, and not “You call this twice”.
2. Give your reason. An order without one sounds like a test of obedience.
3. If you may be missing something, ask a real question: “What happens if this runs twice?”
4. When you disagree, say what you’d prefer and why. Leave room for an answer.
5. Read it once as if someone had written it to you. Take out sarcasm, “obviously” and “just” where they sting.

## An example

![A comment such as “Did you even test this?” points at the author, and it breeds defensiveness. A question such as “What if this runs twice?” points at the code, saveOrder(), and it gets acted on.](visual.svg)

**About the person**

> Did you even test this?

**About the code**

> What if this runs twice? I think `saveOrder()` would store the order two times.

Both reviewers saw the same problem.
The first comment names no problem at all, so the author can only apologize or get angry.
The second points at the function and says what could go wrong.

## When it fits

Use it in every review, and most of all when you’re annoyed or in a hurry.

Being kind doesn’t mean being vague.
“This fails on an empty list” is short, direct and perfectly fine.
If a discussion gets heated, a call can help more than the next comment.

## Learn more

- [How to write code review comments](https://google.github.io/eng-practices/review/reviewer/comments.html), Google. A harsh comment and a better one, side by side.
- [Destructive criticism in software code review impacts inclusion](https://research.google/pubs/destructive-criticism-in-software-code-review-impacts-inclusion/), Gunawardena and others, 2022. In a survey with imagined reviews, women were less motivated to keep working with someone after harsh criticism.
