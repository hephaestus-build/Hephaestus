---
name: Make outside input safe where you use it
summary: When a value from outside goes into a query, a page, a command or a path, pass it in a way that it stays data.
---

## Why it helps

If you glue text from a user into a query, the database can’t tell your words from theirs.
Someone can write a “name” that is really a command, and read or delete what they like.
Pages, shell commands and file paths have the same weak spot.

Safe ways to pass a value exist for all of them.

## How to do it

1. **Database:** use parameters, such as `?` or `$1`. Never build the query from strings with values in them.
2. **Page:** let your framework escape text. Avoid its escape hatches, such as `dangerouslySetInnerHTML` in React.
3. **Command:** pass the program and its arguments as a list, without a shell.
4. **File path:** join it to your folder, resolve it, then check that it’s still inside the folder.
5. **Anything else**, such as a column name to sort by: pick it from a fixed list.

Protect the value at the place where you use it. What’s safe in a page isn’t safe in a query.

## An example

**The input can change the query**

```ts
db.query("SELECT * FROM users WHERE name = '" + name + "'");
```

**The input stays a name**

```ts
db.query("SELECT * FROM users WHERE name = ?", [name]);
```

Try it with the name `' OR '1'='1`.
In the first query, the condition becomes true for everyone, and all users come back.
In the second, the database looks for a person with that strange name and finds nobody.

## When it fits

Use it for every value you didn’t write yourself.
That includes data from your own database, because someone once typed it in.

A fixed text in your code needs no protection.
Checking the input early is still useful, but it doesn’t replace this: a name such as O’Brien is valid and contains a quote.

## Learn more

- [SQL injection prevention cheat sheet](https://cheatsheetseries.owasp.org/cheatsheets/SQL_Injection_Prevention_Cheat_Sheet.html), OWASP. Parameters in several languages.
- [Cross site scripting prevention cheat sheet](https://cheatsheetseries.owasp.org/cheatsheets/Cross_Site_Scripting_Prevention_Cheat_Sheet.html), OWASP. What is safe in which part of a page.
- [OS command injection defense cheat sheet](https://cheatsheetseries.owasp.org/cheatsheets/OS_Command_Injection_Defense_Cheat_Sheet.html), OWASP. The same for shell commands.
