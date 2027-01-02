---
name: Declare permissions truthfully and ask at the point of use
summary: Ask for access when a feature needs it, and say in plain words what the app will do with it.
---

## Why it helps

A question about the camera right after the start has no context, so people are less likely to say yes.
iOS shows it only once. After that, they have to change it in Settings.

Asked at the right moment, the question explains itself.
They tapped “Scan”, so of course you need the camera.

## How to do it

1. Check whether you need the access at all. The system photo picker, for example, works without it.
2. Add the text for it, such as `NSCameraUsageDescription`. Without one, the app can crash when it asks.
3. Say what you do and what the person gets: “To scan receipts and fill in the amount.”
4. Ask when they start the feature.
5. Plan for a no. Offer another way, and say how to change it later.

## An example

![Asked at launch, a camera prompt that says only “Access needed” leaves the user guessing why. Asked when needed, after the user taps Scan, a camera prompt that says “To scan receipts” lets the user see why.](visual.svg)

**At the start of the app**

> “Receipts” would like to access the camera.
>
> Camera access is needed.

**After a tap on “Scan a receipt”**

> “Receipts” would like to access the camera.
>
> To scan your receipt and fill in the amount.

The first text only repeats the question.
The second answers the one that people have: what for?

## When it fits

Use it for everything that iOS asks the person about, such as camera, location, contacts or notifications.
Notifications need no text from you, but the right moment counts just as much.

If the whole app is about the access, such as a map that opens at your position, asking at the start can be right.

## Learn more

- [Privacy](https://developer.apple.com/design/human-interface-guidelines/privacy), Apple. When to ask, with good and weak texts.
- [Requesting access to protected resources](https://developer.apple.com/documentation/uikit/requesting-access-to-protected-resources), Apple. The keys and what happens without them.
- [Explanation beats context](https://www.usenix.org/conference/usenixsecurity21/presentation/elbitar), Elbitar and others, 2021. In a study with Android mockups, requests with a reason and requests in context were granted more often.
