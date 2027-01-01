---
name: Ship a preview with each new view
summary: Add a preview with typical data to each new SwiftUI view, so that anyone can see it without running the app.
---

## Why it helps

To see a screen deep inside an app, you start it, sign in and find your way there.
Your reviewer would have to do the same, and may not.
With a preview, they see it next to the code.

You profit first.
You can look at the empty list, the long name and the error in one minute, and you don’t have to cause them.

## How to do it

1. Add a `#Preview` below the view while you build it.
2. Use data that looks real: names of different lengths, a price, a date.
3. Add a preview for each state that looks different, such as empty, loading or failed.
4. Give each one a name: `#Preview("Empty")`.
5. Pass the data in. A preview that needs the network shows something else every day.

## An example

![Code only: ReceiptList has no preview, so it stays unseen until someone runs the app. Code and preview: a #Preview shows ReceiptList with Coffee €3 and Bagel €9.50, so it is seen in review.](visual.svg)

**Shows an empty screen**

```swift
#Preview {
    ReceiptList(receipts: [])
}
```

**Shows what people will see**

```swift
#Preview("Two receipts") {
    ReceiptList(receipts: [
        Receipt(name: "Coffee", price: 3),
        Receipt(name: "Bagel with cream cheese and salmon", price: 9.5),
    ])
}

#Preview("Empty") {
    ReceiptList(receipts: [])
}
```

The first preview is there, but you can’t see a single row.
In the second, the long name shows right away whether the price still fits next to it.

## When it fits

Use it for each new view that draws something.

A small view that only appears inside another can be covered by the preview of that one.
If a view is hard to preview, take it as a hint. It may be loading its own data.

## Learn more

- [Previews in Xcode](https://developer.apple.com/documentation/swiftui/previews-in-xcode), Apple. How previews work and what you can change in them.
- [Build programmatic UI with Xcode Previews](https://developer.apple.com/videos/play/wwdc2023/10252/), Apple, 2023. A talk with many examples.
