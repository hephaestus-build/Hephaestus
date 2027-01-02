---
name: Draw who owns what
summary: Put the values of one screen on paper and find the one view that owns each of them.
done-when: Each stored value has one owner on your drawing, and you noted where the code differs, or that it doesn’t.
minutes: 15
---

1. Draw the views of a screen as boxes inside boxes.
2. Write down every value that can change while the screen is open.
3. For each value, mark the views that read it and the views that change it.
4. The owner is the lowest box that contains all of these marks. Write the value there.
5. Cross out values that can be calculated from others, such as a count. Write next to them what they come from.
6. Compare your drawing with the code. Note each value that’s stored twice, or higher than it needs to be.

If a value has marks all over the app, it belongs in a shared model. Draw that as a box of its own.
