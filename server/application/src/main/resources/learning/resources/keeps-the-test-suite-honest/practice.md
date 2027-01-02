---
name: Keep the test suite honest
summary: When a test fails, find out why before you change, skip or delete it, and say why if it has to go.
---

## Why it helps

A failing test tells you something.
If you switch it off, the build turns green and the problem is still there, now without an alarm.
Do that a few times and nobody trusts a green build anymore.

## How to do it

1. Ask what the test protects. Its name and its history usually tell.
2. Decide who’s right. If the code is wrong, fix the code.
3. If the behavior changed on purpose, update the test, and keep it as strict as before.
4. If the behavior is gone, delete the test and say so in the description.
5. If you have to skip it for now, write the reason next to it and open an issue.

A test that fails only sometimes is a problem of its own.
Look for the cause, such as timing or data from another test.

## An example

After a change, `roundsToFullCents` fails.

**Turns off the alarm**

```java
@Disabled
@Test
void roundsToFullCents() { … }
```

**Keeps it, or explains why not**

```java
// The test stays as it was.
// The change had dropped the rounding, so that is fixed.
@Test
void roundsToFullCents() { … }
```

> Or, in the description: “Removed `roundsToFullCents`. Prices are whole cents from the start now, so nothing gets rounded.”

In the first version, customers may see wrong prices, and nobody is told.
Both answers in the second are fine. What they share is that somebody found out why the test failed.

## When it fits

Use it whenever your change touches an existing test.

Moving, renaming or splitting a test is fine, as long as it still checks the same things.
A test that only repeats another one can go. Say which one stays.

## Learn more

- [Unit testing](https://abseil.io/resources/swe-book/html/ch12.html), Software Engineering at Google, 2020. When a change should touch existing tests, and when it shouldn’t.
- [Disabling tests](https://docs.junit.org/current/writing-tests/disabling-tests.html), JUnit. How to skip a test with a reason.
- [How disabled tests manifest in test maintainability challenges?](https://doi.org/10.1145/3468264.3468609), Kim and others, 2021. In 15 open-source Java projects, 41% of disabled tests never came back.
