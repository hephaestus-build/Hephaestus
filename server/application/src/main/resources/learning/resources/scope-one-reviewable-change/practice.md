---
name: Keep the change reviewable
summary: Ask for a review of one thing at a time, small enough that your reviewer can read all of it with care.
---

## Why it helps

Attention is limited.
In a long change that mixes topics, some files may only get skimmed.
Problems then hide in the part that nobody really read.

One topic at a time is also easier to merge, to undo and to talk about.
A question about one part doesn’t hold up the others.

## How to do it

1. Before you ask for a review, look through your own change. Where would you start to skim? That’s a good place to split.
2. Put each part that works without the others in its own pull request or merge request.
3. Do groundwork first. Move or rename code in one change, so the next one shows only the new behavior.
4. Remove old code last, once nothing uses it anymore.
5. Point out files that a tool wrote, such as a lockfile. Then your reviewer knows what to read.

![Three changes follow in order. The first only moves or renames code, the second adds only the new behavior, and the third removes old code after nothing uses it.](split-order.svg)

## An example

![In one sprawling pull request with auth, cache and retry work, the reviewer reads the auth code carefully and skims the rest. When each topic is its own pull request, each one is read carefully.](visual.svg)

**Hard to review**

> **Improve sign-in**
>
> New sign-in check, a cache for user data, and a retry for failed requests.

**Easy to review**

> 1. **Check the account status at sign-in**
> 2. **Cache user data for one minute**
> 3. **Retry failed requests once**

The first title hides two other topics.
A reviewer who knows sign-in well may not be the right person for the cache.
With three changes, each gets its own reader, and a doubt about the retry doesn’t block the sign-in fix.

## When it fits

Use it whenever a person will read the change.
What counts is the reading, and not the number of lines.
Renaming one function in 40 files is long and easy. Ten lines in three unrelated places can be hard.

Don’t split so far that a part makes no sense alone.
Each change should explain itself and leave the project working.

## Learn more

- [Small CLs](https://google.github.io/eng-practices/review/developer/small-cls.html), Google. Why small changes get better reviews, and several ways to split one.
- [Characteristics of useful code reviews](https://doi.org/10.1109/MSR.2015.21), Bosu, Greiler and Bird, 2015. In five Microsoft projects, the share of useful comments fell as changes had more files.
- [Parallel change](https://martinfowler.com/bliki/ParallelChange.html), Danilo Sato, 2014. How to replace code in steps without breaking the people who use it.
