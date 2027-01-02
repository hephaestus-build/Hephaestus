---
name: One discount, three tests
summary: Three orders, and three mistakes in the code. Which of the mistakes does an order of exactly €50 find?
---

A shop gives 10% off every order from €50.

```ts
export function priceOf(total: number): number {
  return total >= 50 ? total * 0.9 : total;
}
```

## Before you read on

Which orders would you test?
Write down three, and the price that you expect for each.

## One way to choose

| Order | Price | Why this one |
| --- | --- | --- |
| €100 | €90 | The normal case with a discount |
| €50 | €45 | Exactly at the limit |
| €49.99 | €49.99 | The last order without a discount |

At €50 the discount starts. One cent below, it doesn’t apply.

## Does it work?

Break the code in three ways, and see which test notices.

| Break | €100 | €50 | €49.99 |
| --- | --- | --- | --- |
| `>` instead of `>=` | passes | **fails** | passes |
| `40` instead of `50` | passes | passes | **fails** |
| No discount at all | **fails** | **fails** | passes |

Look at the first row.
Without the order of exactly €50, nobody would notice that break.

## Your turn

- Which of the three tests could you leave out, and still notice all three breaks?
- What should the shop charge for €50.01? The code says 45.009. Which test is missing?
