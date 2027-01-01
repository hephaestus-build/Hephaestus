---
name: Use structured concurrency safely
summary: In Swift, tie asynchronous work to what needs it, so that it ends when nobody waits for the result anymore.
---

## Why it helps

Work that nobody owns goes on after the screen is gone.
It uses battery and data, and sometimes it comes back late and overwrites something newer.
Such bugs show up on a slow train connection, and maybe never at your desk.

Swift can end the work for you.
It only has to know where the work belongs.

## How to do it

1. Start what a screen needs with `.task`. SwiftUI cancels it when the view goes away.
2. If the work depends on a value, use `.task(id: query)`. A new value cancels the old work and starts again.
3. In a button, `Task { … }` is fine. Ask whether the work should go on when the screen closes: a save should, a search shouldn’t.
4. Change what the screen shows on the main actor. Marking the model with `@MainActor` does that.
5. For several things at once, use `async let` or a task group. They end together.

## An example

![An unscoped task, Task {…} inside .onAppear in DetailView, keeps the fetch running when the view closes. A view-scoped task, .task {…} on DetailView, cancels the fetch when the view closes.](visual.svg)

**Runs on without the screen**

```swift
DetailView(item: item)
    .onAppear {
        Task { await model.load(item) }
    }
```

**Ends with the screen**

```swift
DetailView(item: item)
    .task { await model.load(item) }
```

If someone opens ten items quickly and goes back each time, the first version still loads all ten.
The second one asks each load to stop as soon as its screen is gone.
The code inside has to play along: `URLSession` does, and a long loop of your own can check `Task.isCancelled`.

## When it fits

Use it when you start asynchronous work from a view or a model.

`Task.detached` cuts every connection, including the cancellation. You’ll rarely need it.
To keep a slow request from blocking the screen, `await` is enough.

## Learn more

- [Concurrency](https://docs.swift.org/swift-book/documentation/the-swift-programming-language/concurrency/), The Swift Programming Language. Tasks, groups and cancellation.
- [Discover concurrency in SwiftUI](https://developer.apple.com/videos/play/wwdc2021/10019/), Apple, 2021. A talk about `.task` and the main actor.
