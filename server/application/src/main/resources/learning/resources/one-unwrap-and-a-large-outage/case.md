---
name: One unwrap and a large outage
summary: In November 2025, a file grew larger than expected and stopped a program that many websites depend on.
---

## What happened

Cloudflare sits between many websites and their visitors.
On each of its servers, a program reads a file that helps to recognize bots.
The file is made every five minutes, by Cloudflare itself.

The program reserved space for 200 entries. About 60 were in use, so that looked like plenty.

On November 18, 2025, a change to database permissions made a query return many rows twice.
The file grew past 200 entries.
In the newer version of the program, the check returned an error, and the code called `unwrap()` on the result.
In Rust, `unwrap()` takes the value out of a result. If there’s an error instead, the thread that runs it panics and stops.
Visitors saw error pages.

The older version of the program didn’t stop. It gave every request the score 0, which means “not rated”.
Some websites block visitors with a low score, so their rules kept real people out.

Cloudflare put back an earlier file that had worked. About three hours after the start, most of the traffic flowed again.

## Stop and think

- The code did check the limit. What was missing?
- Two versions failed in two ways. Which one would you notice first?
- What could the program have done with a file that’s too large?

## What you can take from it

A limit needs an answer to the question “and then?”.
Here, going on with the last file that worked could have been one.

Data from your own systems can be wrong, too.
Cloudflare wrote afterwards that it wants to check its own files the way it checks input from users.

## Read more

[Cloudflare outage on November 18, 2025](https://blog.cloudflare.com/18-november-2025-outage/), Cloudflare, 2025. With the query, the code and the timeline.
