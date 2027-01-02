---
name: Same code, two rules
summary: Three pairs of code that look alike. Decide for each whether it should become one.
---

These lines come from a small online shop.
Each one is from a different file, and the code around it isn’t shown.

**Pair 1**

```ts
// cart.ts
const shipping = total >= 50 ? 0 : 4.9;
// confirmation-email.ts
const shipping = total >= 50 ? 0 : 4.9;
```

**Pair 2**

```ts
// profile.ts
const MAX_NAME_LENGTH = 40;
// product-list.ts
const PRODUCTS_PER_PAGE = 40;
```

**Pair 3**

```ts
// invoice.ts
const address = `${name}\n${street}\n${zip} ${city}`;
// parcel-label.ts
const address = `${name}\n${street}\n${zip} ${city}`;
```

## Before you read on

For each pair, answer two questions.
Who decides when it changes? Would the other one be wrong if it stayed behind?

## One way to see it

| Pair | Who decides | Together? |
| --- | --- | --- |
| 1 | The shop sets one price for shipping | Yes. If only the cart changes, the email is wrong. |
| 2 | One is about names, the other about the page | No. Only the number is the same. |
| 3 | The tax office for the invoice, the carrier for the label | Probably not. |

Pair 3 is the hard one, because today every character is the same.
Then the carrier wants the country on the last line, and the invoice should stay as it is.
You could share the address and add the country only on the label, or keep the two apart.

So the characters don’t decide it.
The reason behind them does.

## Your turn

- What would you name the rule in pair 1?
- What would you do with pair 3: share the address and add the country, or keep both? What does your choice cost?
