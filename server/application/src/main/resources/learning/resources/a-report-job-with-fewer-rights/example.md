---
name: A report job with fewer rights
summary: A job can delete rows from every table, and only needs three of them for its report. Which permissions does it need?
---

A job runs every night.
It adds up the orders of the day by the name of the product, and adds one row for each to `daily_report`.
The database is PostgreSQL. It also has a table `customers`, the only one with addresses.

Someone set up the access of the job like this:

```sql
GRANT ALL ON ALL TABLES IN SCHEMA public TO report_job;
```

## Before you read on

What does this job need?
Write it down as a list: which table, and whether it reads or writes.

## Find out what it uses

| The job … | Needs |
| --- | --- |
| reads the orders | `SELECT` on `orders` |
| looks up the names of the products | `SELECT` on `products` |
| saves its result | `INSERT` on `daily_report` |

## The narrower version

```sql
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM report_job;
GRANT SELECT ON orders, products TO report_job;
GRANT INSERT ON daily_report TO report_job;
```

This holds if `report_job` owns no table and has no other permissions on tables, for example through a second role.
So check it: sign in as `report_job`. Saving a report works, and reading `customers` is refused.

## What it’s worth

| If someone gets the password of the job | Before | After |
| --- | --- | --- |
| Read the orders | yes | yes |
| Read customers and their addresses | yes | no |
| Delete all orders | yes | no |

The first row stays. The job needs the orders, so that risk remains.
Ask whether it needs every column of them.

## Your turn

- Next month, the job should replace a wrong report. What does it need then, and on which table?
- Who would notice if the job suddenly wasn’t allowed to read `products`?
