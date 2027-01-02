---
name: Question one place that can crash
summary: Find a line that takes success for granted, and ask what happens there if it’s wrong.
done-when: You know where the value comes from and what happens without it, and noted a way out or why it can’t fail.
minutes: 15
---

1. Open the file you’re working on. Look for a value or a call that the code takes for granted. Examples are `value!` and `try!` in Swift, `unwrap()` in Rust, and `!!` in Kotlin.
2. Choose one. Where does the value come from? Could a person, a file, a network or another system make it fail?
3. What stops if it does: this one request, a part of the program, or all of it?
4. If it can fail, write down the way out: a message, a default, or an error for the caller.
5. If it can’t, write down why. If the sentence contains “should”, go back to step 4.

In languages without such an operator, look for the first line that would fail on an empty value.
