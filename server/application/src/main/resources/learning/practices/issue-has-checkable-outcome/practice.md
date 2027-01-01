---
name: Say how you’ll know it’s done
summary: In an issue, write down what will be true when the work is finished, so that anyone can check it.
---

## Why it helps

“Improve the export” can go on forever, or stop too early.
A few sentences about the result tell the person doing the work when they can stop.
They also tell a reviewer what to look at.

Writing them down early shows where people expect different things.
That’s much easier to sort out before the work than after it.

## How to do it

1. Imagine the work is done. What can somebody do or see that they can’t today?
2. Write each point so that the answer is yes or no, such as “An empty search shows all issues”.
3. Think of a case that is empty or goes wrong, and say what should happen then.
4. If you want something to be faster or smaller, name the number and where you’ll measure it.
5. For a bug, say what should happen instead.
6. If the topic is large, split it into smaller issues. Each one gets its own finish line.

## An example

**Open-ended**

> **Make export better**
>
> The export is confusing and should be improved.

**Easy to check**

> **Export results as CSV**
>
> Done when:
>
> - The download is a valid CSV with one row for each result.
> - Names such as “Zoë” look right when you open the file.
> - With no results, the page says so and offers no download.

Two people could finish the first issue in very different ways, and both would be right.
With the second, they’d agree on whether it’s done.
It still leaves open how to build it, so the person doing the work can choose.

## When it fits

Use it once somebody is going to do the work.
A few points are usually enough. If the list keeps growing, it may be more than one issue.

A question, a discussion or a rough idea needs no finish line yet.
When you want to find something out, the result can be an answer: “We know whether the library works offline.”

## Learn more

- [INVEST in good stories, and SMART tasks](https://xp123.com/invest-in-good-stories-and-smart-tasks/), Bill Wake, 2003. Why it’s a warning sign when nobody knows how to test a story.
- [Given When Then](https://martinfowler.com/bliki/GivenWhenThen.html), Martin Fowler. A simple form for a point with a starting state, an action and a result.
- [Acceptance testing](https://agilealliance.org/glossary/acceptance/), Agile Alliance. How teams turn such points into tests that pass or fail.
