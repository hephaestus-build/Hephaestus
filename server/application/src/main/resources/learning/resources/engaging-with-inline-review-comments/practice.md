---
name: Respond to each review comment
summary: Answer every request in a review, with a change they can see at that place, or with words that say what happens instead.
---

## Why it helps

A reviewer gave your work time and thought.
If nothing changes there and nobody replies, they can’t tell whether you disagree or never saw it.
They have to read everything again to find out.

You gain something too.
Explaining why you’d rather keep your version sometimes convinces the reviewer, and sometimes changes your own mind.

## How to do it

1. Go through the comments one by one. For each, decide: change it, decline it, ask back, or do it later.
2. If you change that place, the new version shows it. If you change something elsewhere, reply with where: “Done in 4f2e9a1.”
3. If you disagree, say why. A reason is a full answer.
4. If you don’t understand the comment, ask. Guessing costs more time.
5. If it should wait, open an issue and link it in your reply.

After many small fixes, one note is enough: “All the naming comments are done in 4f2e9a1.”

## An example

> **Reviewer:** Could we load the users in one query? This sends one for each row.

**Leaves the reviewer guessing**

> *(merged, with the same lines and no reply)*

**Closes the loop**

> **Author:** Good point, done in a2b1c3.

**Closes it just as well**

> **Author:** I’d like to keep it. The list has five rows at most, and one query would need a new endpoint. Does that work for you?

The last reply turns the request down and still helps.
It gives a reason that the reviewer can check, and it leaves the door open.

## When it fits

Use it for every comment that wants something from you, also from an automated review.
“Could you” and “maybe” can be polite ways to ask for a change.

Praise, thanks and side remarks don’t need a reply.
If an idea is marked as optional, you’re free to leave it. A short “Leaving this as it is” is still kind.

## Learn more

- [Handling reviewer comments](https://google.github.io/eng-practices/review/developer/handling-comments.html), Google. How to stay constructive when you disagree.
- [Respectful changes](https://chromium.googlesource.com/chromium/src/+/HEAD/docs/cl_respect.md), Chromium. A guide for authors: how to prepare a review and take part in it.
