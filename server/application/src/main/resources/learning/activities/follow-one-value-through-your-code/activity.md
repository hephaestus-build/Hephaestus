---
name: Follow one value through your code
summary: Choose something that a stranger can type or send, and follow it from where it comes in to where it’s used.
done-when: For one path, you can point to what keeps the value harmless, or you noted what you still have to check.
minutes: 25
---

1. In the part you’re working on, pick one value that comes from outside. Examples are a name, a file name, or a number in the address.
2. Follow it from function to function, to the first place where it’s used. That can be a query, a page, a command, a path or a log.
3. Write down what keeps it harmless there: a parameter, the framework, a fixed list, or nothing.
4. If it’s stored, look for one place that reads it again, and do the same there.
5. Did you write “nothing” or “I don’t know”? That’s where to look first.

If each place has a good answer, look at whose data the value can reach.
What happens if someone sends the number of another person’s order?
