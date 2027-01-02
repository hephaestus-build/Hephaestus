---
name: Two ways to cut a calendar
summary: The same feature, cut into steps in two ways. See what people have when the time runs out after the second step.
---

A sports club wants a page where its members can sign up for training.
There are four weeks of time.

**First way**

1. Create the tables for trainings and members
2. Build the endpoints
3. Build the pages
4. Connect everything and test it

**Second way**

1. Members see next week’s trainings on a page
2. Members can sign up for trainings that have room for everyone
3. Trainings with a limit join, and a full one takes no more people
4. Members get an email if a training is canceled

## Before you read on

After two weeks, the only developer gets ill.
For each way, write down what the club has in its hands.

## Compare them

| After two steps | First way | Second way |
| --- | --- | --- |
| What members can do | Nothing yet | See trainings and sign up for those without a limit |
| What the club learned | Nothing from its members | Whether they use it, and what they ask for |
| Where surprises are | In step 4, when all parts meet | Spread over all the steps |

The second way needs tables and endpoints as well.
It builds only as much of them as each step needs.

It has a price.
Step 3 may need a new column for the limit, and a check for the last free place.
With four weeks and one page, that’s a small price.

## Your turn

- Which step of the second way would you drop first if there were only three weeks?
- Look at your own list. After which step could someone use something for the first time?
