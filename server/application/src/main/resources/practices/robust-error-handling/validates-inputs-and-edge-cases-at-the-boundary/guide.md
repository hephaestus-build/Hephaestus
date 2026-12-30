## How to do it

- Find where your change reads request data, configuration, defaults, environment values or decoded network or file data. Include bundled files and stored lists that users fill.
- Include text you parse or use as a number and results from third-party or remote calls, even with local arguments.
- Find where the same change indexes or slices that value, divides by it or converts it to an integer. Include a minimum, maximum, average or call that needs a minimum length.
- For each line, ask what its obvious bad case is, such as empty, missing, zero, or out of range.
- Rule out that case before the line runs. Return early, reject the input with a clear error, use a safe default, or catch the failure. For example, instead of dividing by the item count from a response, return early when the count is zero.

## When it does not apply

- Your change lacks either the outside value or a use that can fail or give a wrong result.
- Your function, view or component only receives a parameter or prop from your own code. Check outside data where it enters your program.
- You only use framework callback arguments, view state, local counters or collections, sentinels, literals, constants or values a control limits.
- You only compare, return, save, pass on, show, sort, filter or count values. An empty list sorts correctly. Check length only where the operation needs it.
- A wrong rule, comparison or classification is a logic error.

## Common mistakes

- Trying to check every possible value. Instead, find the obvious input that breaks the line, such as an empty list, and rule out that one.
- Checking a smaller case than the line needs. A check for an empty list protects `items[0]`, but not `items[1]`. Instead, check for as many items as the line reads.
- Trusting a parsed number when you divide by it or use it as an index. Parsing only proves its type. Instead, also check that it is not zero or out of range before that line.
- Starting a minimum at the largest possible number and showing it while the list is empty. Instead, show an empty state or a sensible default.

## Sources

- [Input Validation Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Input_Validation_Cheat_Sheet.html), OWASP. Check each value before use, including the range of a parsed number. Reject bad input with a clear error.
- [CWE-20: Improper Input Validation](https://cwe.mitre.org/data/definitions/20.html), MITRE. Lists sizes, positions and types to check, with an example of a zero size that the code did not reject.
- [CWE-369: Divide By Zero](https://cwe.mitre.org/data/definitions/369.html), MITRE. A division by zero usually comes from a value that the code did not expect.
- [Collection Types](https://docs.swift.org/swift-book/documentation/the-swift-programming-language/collectiontypes/), The Swift Programming Language, the Swift project. An index outside an array causes a runtime error, and an empty array has no valid index.
