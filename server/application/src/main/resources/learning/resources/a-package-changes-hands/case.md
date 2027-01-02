---
name: A package changes hands
summary: In 2018, someone took over a popular package and added hidden code to it. It was made to steal the keys of some Bitcoin wallets.
---

## What happened

event-stream was a popular package for JavaScript.
Someone took over looking after it, by posing as a maintainer.

On September 9, this person released a version with a new dependency, flatmap-stream.
It contained hidden code that did nothing in almost every project.
It waited for one app, a wallet for Bitcoin named Copay.
When that app was built, the code became part of it. It was made to steal the keys of people with a large balance.

npm was told on November 26. It removed flatmap-stream and version 3.3.6 of event-stream.
By then, several versions of Copay had shipped with the code.

## Stop and think

- Which change could someone have seen in the lockfile in September?
- Why did tests and everyday use not show the problem?
- Who can release a new version of the packages that you use most?

## What you can take from it

You trust the people behind a package, and they can change.
A lockfile keeps the version the same until you decide to update.
A look at what an update brings along can show a new name that nobody asked for.

You can’t read everything.
Fewer packages mean fewer people whom you have to trust.

## Read more

[Details about the event-stream incident](https://blog.npmjs.org/post/180565383195/details-about-the-event-stream-incident), npm, 2018. How the code hid itself, step by step.
