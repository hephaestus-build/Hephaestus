---
name: Make the UI accessible by default
summary: Build each screen so that people can use it with a screen reader, with large text and without relying on color.
---

## Why it helps

Some people hear your app. Others need the text twice as large, or can’t tell red from green.
For them, a missing label isn’t a small flaw. It’s a button that they can’t use.

SwiftUI gives you much of this for free.
What’s left can be a single line, and it’s easiest to add while you build the view.

## How to do it

1. Give every button that shows only an icon a name that says what it does.
2. Describe an image that tells something. Hide one that only decorates with `.accessibilityHidden(true)`.
3. Use text styles such as `.font(.body)`. They grow with the size that the person has chosen.
4. Give text room to grow. A fixed height cuts it off.
5. When color means something, add a word or a symbol.
6. Turn on VoiceOver and use your screen once with your eyes closed.

## An example

![For an icon with no label, the screen reader says “Button”, so the user guesses. For an icon with a label, the screen reader says “Share, button”, so the user can share.](visual.svg)

**Silent for some people**

```swift
Button { share() } label: {
    Image("share-arrow")
}
```

**Says what it does**

```swift
Button { share() } label: {
    Image("share-arrow")
}
.accessibilityLabel("Share")
```

Both buttons look the same.
With VoiceOver, the first can’t tell you what it’s for. The second says “Share, button”.

## When it fits

Use it for everything a person can see or select.

Don’t label what already speaks. A `Text` and a button with words have a name.
More words don’t help either: “Share” is better than “Button to share this item”.

## Learn more

- [VoiceOver](https://developer.apple.com/design/human-interface-guidelines/voiceover), Apple. What to label and what to hide.
- [Typography](https://developer.apple.com/design/human-interface-guidelines/typography#Supporting-Dynamic-Type), Apple. How to design for larger text.
- [Accessibility](https://developer.apple.com/design/human-interface-guidelines/accessibility), Apple. The wider picture, with color and motion.
