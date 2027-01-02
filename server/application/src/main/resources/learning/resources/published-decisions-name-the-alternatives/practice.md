---
name: Write down what else you considered
summary: When you record a decision, name the other options you took seriously and what spoke against each.
---

## Why it helps

Decisions age.
A library gets abandoned, traffic grows, the team changes, and someone asks: should we still do it this way?
If the record only praises the winner, they have to do the whole search again.

With the other options and the reasons against them, they can check one sentence.
Is that reason still true?

## How to do it

1. List the options you really looked at. Two or three can be enough, and “change nothing” may be one of them.
2. For each one you didn’t take, write what spoke against it: a limit, a cost, a risk.
3. Be fair. Say what was good about it, too.
4. If there was only one way, say what ruled out the others.
5. Name what would make you decide again: “If we get more than one server, look at this again.”

## An example

**Praises the winner**

> We use Postgres. It’s fast, reliable and well known. We also considered SQLite.

**Keeps the decision open to new facts**

> We use Postgres.
> SQLite would be simpler to run, with no server at all. But it allows one writer at a time, and our imports write in parallel.
> If the imports move to a single job, SQLite is worth another look.

Everything in the first text is true of Postgres in any project.
The second is about this project. It tells a later reader exactly which fact the decision rests on.

## When it fits

Use it when you write down a decision that had real alternatives.

A how-to guide or meeting notes don’t need it.
Don’t invent options to fill a section. A reader notices, and it makes the real reasons harder to see.

## Learn more

- [Markdown architectural decision records](https://adr.github.io/madr/), the MADR project. A template with a place for options and their pros and cons.
- [Architecture decision records overview](https://docs.cloud.google.com/architecture/architecture-decision-records), Google Cloud. What a record is for and when to write one.
- [Appropriate uses for SQLite](https://sqlite.org/whentouse.html), SQLite. A fine example of a project that says when to choose something else.
