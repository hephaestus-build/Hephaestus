---
name: A small package disappears
summary: In March 2016, a package named left-pad was removed, and thousands of projects could no longer be built. What could they have known?
---

## What happened

On March 22, 2016, a developer removed more than 270 of their packages from npm after a dispute over a name.
One of them was left-pad, a small helper that adds characters to the start of a text.

Soon, npm saw hundreds of failures every minute.
Many of these projects didn’t use left-pad themselves.
It came with another package, which came with another one, such as Babel.

Someone published a copy with the same function within ten minutes.
Many builds still failed, because a package in between asked for version 0.0.3 and no other.
After two and a half hours, npm had restored the original.

## Stop and think

- How would a project have found out that it depended on left-pad?
- A new version with the same function was there after ten minutes. Why didn’t that help everyone?
- What would have kept your project going on that day?

## What you can take from it

You depend on everything that your packages depend on.
One command shows you all of them, for example `npm ls --all`.

A package being small doesn’t make it harmless.
For a few lines that you understand, your own function can be the simpler choice.

Today, npm limits when a package can be removed while others depend on it.
A download can still fail. What would your build need then?

## Read more

[kik, left-pad, and npm](https://blog.npmjs.org/post/141577284765/kik-left-pad-and-npm), npm, 2016. How npm itself told the story that week.
