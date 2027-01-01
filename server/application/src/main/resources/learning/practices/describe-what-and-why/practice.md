---
name: Describe what changed and why
summary: Tell your reviewer what the change does and which problem or goal is behind it, before they open the code.
---

## Why it helps

Code shows what it does. It rarely shows why somebody wanted it.
A reviewer who knows the reason can check whether your change solves the problem, and may know a simpler way.
Without it, they have to work out your intention from the code.

The description also stays useful after the merge.
Someone will wonder later why this code exists, and that someone may be you.

## How to do it

1. Write a title that names the change, like an instruction: “Cache user lookups on the dashboard”.
2. Add a sentence or two about the reason. What was the problem, and for whom? Or what becomes possible now?
3. Give the reason for the whole change first. Reasons for single choices inside it can follow.
4. If there’s an issue, link it and repeat its main point. Your reader shouldn’t need a second page to follow you.
5. Read the description again before the merge. If the work took another direction, update the text.

## An example

**Leaves the reader guessing**

> **Update dashboard**
>
> Added a cache and changed `UserService`.

**Brings the reader along**

> **Cache user lookups on the dashboard**
>
> The dashboard loads every user again each time it draws, so it stalls for big teams.
> This change keeps the users for one minute. A new name can take that long to show up.

Both descriptions are true.
The first lists parts that the reviewer will see in the code anyway.
The second gives the reason and the price of the solution.
Now the reviewer can think about what matters: is one minute all right?

## When it fits

Use it for every change that somebody else will read, now or later.
How much you write depends on the change.
“Fix a typo in the sign-in text” already says what and why.

If you share a draft to get early thoughts, say what you’d like to hear about.
The full description can wait until the change has settled.

## Learn more

- [Writing good CL descriptions](https://google.github.io/eng-practices/review/developer/cl-descriptions.html), Google. Good and weak descriptions side by side. “CL” is Google’s word for a change.
- [Describe your changes](https://www.kernel.org/doc/html/latest/process/submitting-patches.html#describe-your-changes), the Linux kernel. Start with the problem and what people notice of it, then say what you did.
- [Confusion in code reviews](https://doi.org/10.1109/SANER.2019.8668024), Ebert and others, 2019. A missing reason was among the most frequent causes of confusion for reviewers.
