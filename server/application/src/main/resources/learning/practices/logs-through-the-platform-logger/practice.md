---
name: Log through the platform logger, not print
summary: Report what happens inside a running app through the logger your project uses, with a level that fits.
---

## Why it helps

When something goes wrong for a user, the log may be all you have.
A `print` gives you a line of text without a time, a level or a place.
Among thousands of lines, you won’t find it, and maybe nobody collects it at all.

A logger adds these facts for you.
You can ask for the errors of the last hour and get exactly those.

## How to do it

1. Look at the code around you and use the same logger.
2. Choose the level by who should notice. An error needs someone to act. A debug message is only for you.
3. Add what you need to find the cause, such as an order number and the error itself.
4. Leave out passwords, tokens and personal details. Other people may read the log.
5. If a message was only for today, remove it before you share the code.

## An example

![print("Save failed") writes plain text Save failed to the console, with no level to filter by. log.error("Save failed") writes ERROR Save failed to the platform log, so it is filterable by level.](visual.svg)

**Gets lost**

```python
print("save failed")
```

**Can be found**

```python
logger.exception("Could not save order %s", order.id)
```

In Python, `logger.exception` belongs in an `except` block. It logs at the error level and adds the stack trace.
So the second line tells you when it failed, for which order and where in the code.

## When it fits

Use it in apps and services that run without you watching.

`print` is right when the text is the result, as in a command-line tool or a small script.
In a test or while you try something out, print as much as you like.

## Learn more

- [Logging HOWTO](https://docs.python.org/3/howto/logging.html), Python. When to print and when to log, and what each level means.
- [Generating log messages from your code](https://developer.apple.com/documentation/os/generating-log-messages-from-your-code), Apple. The logger on Apple platforms, and how it hides private values.
- [Logging cheat sheet](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html), OWASP. What to leave out of a log.
