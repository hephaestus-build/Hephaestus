---
name: Validate inputs and edge cases at the boundary
summary: Where a value enters your code from outside, check what you rely on and decide what happens when it’s missing, empty or out of range.
---

## Why it helps

You write code with a normal value in mind. Users and other services send the rest.
An empty list or a zero then crashes something deep inside, far from where the value came in.

A check at the entrance turns that into a clear message.
Behind it, the rest of your code can rely on the value and stays simple.

## How to do it

1. Find where values come in: a form, a request, a file, a setting, an answer from another service.
2. For each, ask what the code after it needs. At least one item? A number above zero? A known word?
3. Try the awkward ones in your head: nothing, zero, one, too many, the wrong kind.
4. Decide what happens: refuse with a clear message, use a sensible default, or show an empty state.
5. Check once at the entrance, so the code inside doesn’t have to.

## An example

**Works until the list is empty**

```python
def average(ratings):
    return sum(ratings) / len(ratings)
```

**Knows what empty means**

```python
def average(ratings):
    if not ratings:
        return None  # no ratings yet, the page shows a dash
    return sum(ratings) / len(ratings)
```

A new product has no ratings, so the first version fails on the day it’s added.
The second version decides what “no ratings” means. That’s the real work here, and it’s a decision about the product.

## When it fits

Use it wherever a value comes from a person, a file, a network or another team’s code.

Inside your own code, you don’t need the same check in every function.
If the types or an earlier check already rule a case out, trust them.
And you can’t think of everything: start with what’s likely.

## Learn more

- [Input validation cheat sheet](https://cheatsheetseries.owasp.org/cheatsheets/Input_Validation_Cheat_Sheet.html), OWASP. What to check, with security in mind.
- [Parse, don’t validate](https://lexi-lambda.github.io/blog/2019/11/05/parse-don-t-validate/), Alexis King, 2019. How to check once and let the types remember it. The examples are in Haskell.
