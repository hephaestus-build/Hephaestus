---
name: Keep an ordinary failure from stopping the program
summary: Save operators that crash the program for states that can’t happen, and give expected failures a way out.
---

## Why it helps

An operator such as `!` in Swift or `unwrap()` in Rust says: I’m sure this works, and if not, stop everything.
For something the user typed, nobody can be sure.
One wrong letter then closes the app, and unsaved work is gone.

With a way out, the same mistake becomes a message, and the person goes on.

## How to do it

1. Look for what can crash. Examples are `!` and `try!` in Swift, `unwrap()` in Rust, `!!` in Kotlin and `panic` in Go.
2. Ask where the value comes from. If a person, a network, a file or a database can make it fail, it will fail one day.
3. There, handle the other case: a message, a default, or an error for the caller.
4. Keep the crash where a failure could only mean a mistake in the program. Say why in a comment or in the message.

## An example

**One typo closes the app**

```swift
let age = Int(ageText)!
save(age)
```

**One typo shows a message**

```swift
guard let age = Int(ageText) else {
    message = "Enter your age as a number."
    return
}
save(age)
```

In the first version, “abc” ends the program.
In the second, it’s a normal case with a normal answer.

## When it fits

Use it on every path that real people or real data can reach.

Some places are fine for a crash.
A test should stop when something is wrong. So should a server that starts without its configuration.
`URL(string: "https://example.com")!` is fine too, because you can see that the text is a valid address.
If the program notices that its own data is broken, stopping can be safer than going on.

## Learn more

- [To `panic!` or not to `panic!`](https://doc.rust-lang.org/book/ch09-03-to-panic-or-not-to-panic.html), The Rust Programming Language. A clear discussion that helps in other languages as well.
- [Error handling](https://docs.swift.org/swift-book/documentation/the-swift-programming-language/errorhandling/), The Swift Programming Language. The ways out that Swift offers.
