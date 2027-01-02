---
name: Preview the state you never see
summary: Find a state of your screen that you’ve never looked at, and make a preview for it.
done-when: You saw one more state or text size in a named preview, or you know which data the view still needs from outside.
minutes: 20
---

1. Choose a view from your current work that takes its data from outside. Write down the states it can be in: empty, loading, failed, one item, very long text.
2. Mark the ones that you’ve never seen on a screen.
3. Write a `#Preview` for one of them and give it a name.
4. Look at it. Does the text fit, and does a person know what to do next?
5. Note what’s wrong, if anything is. Repair it if it’s small.

If the preview needs live data, find what starts the request: the view, a model or a service.
Note where you could pass in sample data. That’s a good next change.

If every state has been on your screen, look at them with the largest text size.
