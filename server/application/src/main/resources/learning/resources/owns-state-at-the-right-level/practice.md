---
name: Give each piece of state one owner
summary: Keep each value of a SwiftUI screen in one place, and pass it to the views that read or change it.
---

## Why it helps

When two views each keep their own copy of a value, they agree until one of them changes.
Then the badge says 2 and the list shows 3, and the bug is hard to find because both views look right.

With one owner, there’s only one answer.
SwiftUI then updates every view that uses it.

## How to do it

1. For each value, ask who needs it. The owner is the lowest view that contains all of them.
2. In the owner, keep a simple value in `@State private var`.
3. Create a shared model once, in the owner. Pass it down, or put it into the environment.
4. If a child only reads the value, pass it as a plain `let`. If it changes it, pass a `@Binding`.
5. Calculate what you can calculate. A count doesn’t need to be stored next to its list.

## An example

![Cart per view: ListView and BadgeView each create their own Cart(), so the views drift apart. Cart passed down: CartView creates Cart() once and passes the cart to both child views, so the views agree.](visual.svg)

**Two carts**

```swift
struct ListView: View {
    @State private var cart = Cart()
}
struct BadgeView: View {
    @State private var cart = Cart()
}
```

**One cart**

```swift
struct CartView: View {
    @State private var cart = Cart()

    var body: some View {
        ListView(cart: cart)
        BadgeView(cart: cart)
    }
}
```

In the first version, adding an item in the list never reaches the badge, because the badge looks at another cart.
In the second, both look at the same one. Here `Cart` is an `@Observable` class.

## When it fits

Use it whenever you add a value that changes while the screen is open.

A value that only one view cares about, such as whether a menu is open, stays in that view.
Don’t move everything to the top just in case. Then every view depends on everything.

## Learn more

- [Managing user interface state](https://developer.apple.com/documentation/swiftui/managing-user-interface-state), Apple. One source of truth, with examples.
- [Managing model data in your app](https://developer.apple.com/documentation/swiftui/managing-model-data-in-your-app), Apple. The same for a shared model.
