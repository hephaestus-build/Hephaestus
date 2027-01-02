---
name: Use adaptive colors so every appearance works
summary: Choose colors by their role, such as main text or background, so that they change with light and dark appearance.
---

## Why it helps

Black text looks right on your bright screen.
In the evening, someone’s phone switches to dark, and the text is gone.
You won’t notice, because your own phone stays light.

A color with a role changes together with its background.
You choose it once, and it works in both.

## How to do it

1. For text, use `.primary` and `.secondary`.
2. For backgrounds, use system colors such as `Color(.systemBackground)`, or a material.
3. Put your own colors into the asset catalog. Give each one a value for light and one for dark.
4. Set text and background together. If one is fixed, the other has to be fixed too.
5. Look at each screen in both. In Xcode, the preview can show them side by side.

## An example

![With text in .black, Coffee €3 shows in light appearance and vanishes in dark. With text in .primary, Coffee €3 shows in both light and dark.](visual.svg)

**Gone in the dark**

```swift
Text("Coffee €3")
    .foregroundStyle(.black)
```

**Readable in both**

```swift
Text("Coffee €3")
    .foregroundStyle(.primary)
```

`.black` names a color, and it stays black whatever is behind it.
`.primary` names a job: the most important text. The system picks the color for it.

## When it fits

Use it for everything that sits on a background you don’t control.

A fixed color is right when it belongs to the content.
White text on a photo that you darkened yourself stays white.
The same goes for a logo.

## Learn more

- [Dark Mode](https://developer.apple.com/design/human-interface-guidelines/dark-mode), Apple. How to choose colors for both.
- [Supporting Dark Mode in your interface](https://developer.apple.com/documentation/uikit/supporting-dark-mode-in-your-interface), Apple. Color sets and system colors in detail.
- [Color](https://developer.apple.com/documentation/swiftui/color), Apple. The colors that SwiftUI offers.
