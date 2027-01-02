---
name: Keep networking and persistence out of views
summary: Let a SwiftUI view describe the screen, and leave loading and saving to a model that the view calls.
---

## Why it helps

A view that loads its own data needs a network before you can see it.
You can’t preview it with sample data, and you can’t test its loading without drawing a screen.

When a model does that work, the view becomes simple: it shows what it gets.
A second screen can use the same model.

## How to do it

1. Put requests, decoding and file access into a model or a service.
2. Give the view what it shows: a list, a text, whether it’s loading.
3. Start the work from the view with one call: `.task { await model.load() }`.
4. In a button, call a method such as `model.save(item)`.
5. Pass the model or its data in from outside, so a preview can use sample data.

## An example

**The view does everything**

```swift
struct SearchView: View {
    @State private var items: [Item] = []

    var body: some View {
        List(items) { Text($0.name) }
            .task {
                let (data, _) = try! await URLSession.shared.data(from: url)
                items = try! JSONDecoder().decode([Item].self, from: data)
            }
    }
}
```

**The view shows, the model loads**

```swift
struct SearchView: View {
    let model: SearchModel

    var body: some View {
        List(model.items) { Text($0.name) }
            .task { await model.load() }
    }
}
```

The second view fits into one look.
`SearchModel` can now handle a failed request and be tested without a screen.

## When it fits

Use it for views that load, save or decode something.

SwiftUI’s own helpers are made for views, so keep them there: `@Query`, `@FetchRequest`, `@AppStorage` and `@SceneStorage`.
You don’t need a separate model for every view either. A small view that only shows its values is fine without one.

## Learn more

- [Managing model data in your app](https://developer.apple.com/documentation/swiftui/managing-model-data-in-your-app), Apple. How views and a model work together.
- [Data essentials in SwiftUI](https://developer.apple.com/videos/play/wwdc2020/10040/), Apple, 2020. A talk about where data and its side effects belong.
