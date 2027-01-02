---
name: Avoid insecure defaults and over-broad permissions
summary: Give each part of your system only the access it needs, and open more only for a reason you can name.
---

## Why it helps

Wide access makes an error message go away fast, so it’s tempting.
It also stays. Nobody notices a door that’s open too far until someone walks through it.

If something does go wrong, narrow access limits the damage.
A stolen key that can only read one folder is a bad day. A key for everything is a disaster.

## How to do it

1. Start with no access and add what’s missing.
2. Name things one by one: this website, this table, this folder. Be careful with `*`.
3. Read what an error asks for before you widen anything. Maybe only one permission is missing.
4. Keep settings for development out of production, such as detailed error pages or skipped certificate checks.
5. Keep passwords, tokens and keys out of the code and out of the log.
6. If you need wide access, write the reason next to it.

## An example

A signed-in page calls your API from `https://app.test`, and the browser blocks it.

![With any origin allowed, both app.test and evil.test read the API. With the named origin https://app.test, app.test reads and evil.test cannot read.](visual.svg)

**Opens it for everyone**

```ts
app.use(cors({ origin: "*" }));
```

**Opens it for your page**

```ts
app.use(cors({ origin: "https://app.test" }));
```

Both make the error disappear.
With the first, a script on any website can read what your API answers to it.
With the second, only your own page can. The change is a few characters long.

## When it fits

Use it when you touch access, keys, settings, file permissions or anything that other systems can reach.

Open can be right: a public list of holidays may be read by every website.
What matters is that somebody decided it.
CORS only controls what scripts in a browser may read. Your API still has to check who is asking.

## Learn more

- [The protection of information in computer systems](https://web.mit.edu/Saltzer/www/publications/protection/Basic.html), Saltzer and Schroeder, 1975. Where “no access by default” and “least privilege” were written down.
- [Security misconfiguration](https://owasp.org/Top10/2025/A02_2025-Security_Misconfiguration/), OWASP Top 10, 2025. Common examples and how to prevent them.
- [Cross-origin resource sharing](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CORS), MDN. How the setting in the example works.
