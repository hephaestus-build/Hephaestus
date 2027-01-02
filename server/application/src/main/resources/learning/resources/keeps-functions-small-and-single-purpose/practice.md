---
name: Keep functions small and single-purpose
summary: Give each function one job that you can name, and keep its main path easy to follow from top to bottom.
---

## Why it helps

To change a function safely, you have to hold all of it in your head.
If it reads a file, adds things up and prints a page, you need to understand three jobs to change one.

A function with one job has an obvious name.
People who read the call often don’t need to read the function at all.

## How to do it

1. Say what the function does in one short phrase. If you need “and then”, look at each part.
2. Move a part into its own function when it has a good name of its own.
3. Handle special cases first and return early. Then the main path isn’t buried in conditions.
4. Keep one level of detail. “Load the order” and “split the string at the comma” don’t belong side by side.

![With nested checks, the main action sits deep inside the conditions. With early returns, each special case returns first, so the main action is easy to find.](early-returns.svg)

## An example

**Three jobs in one loop**

```python
def report(path):
    total = 0
    for line in open(path):
        name, amount = line.split(",")
        total += int(amount)
        print(f"<li>{name}: {amount}</li>")
    print(f"<p>Total: {total}</p>")
```

**One job each**

```python
def report(path):
    rows = read_rows(path)
    print(render_report(rows, total_rows(rows)))
```

The second version reads like a summary.
If the file format changes, you open `read_rows` and leave the rest alone.
You can also test the total without a file or a page.

## When it fits

Use it when you write a function or have to understand one before you can change it.

There’s no right number of lines.
A long function that does one thing step by step can be clearer than eight tiny ones you have to jump between.
If you can’t find a better name than `part2`, leave the code together.

## Learn more

- [Function length](https://martinfowler.com/bliki/FunctionLength.html), Martin Fowler, 2016. Split where the purpose differs from how it’s done, and not by lines.
- [Replace nested conditional with guard clauses](https://refactoring.com/catalog/replaceNestedConditionalWithGuardClauses.html), Martin Fowler. The early return, step by step.
