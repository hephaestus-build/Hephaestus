---
name: Link what an issue builds on
summary: When an issue relies on a decision, a design or an earlier discussion, link the exact place and say what it decides.
---

## Why it helps

“As we agreed” works for the people who were there.
Whoever picks up the issue may have joined last week, or may be you in three months.
Without the link they search, ask around or guess, and a wrong guess turns into the wrong feature.

## How to do it

1. Look for phrases such as “as discussed”, “like in the design” or “per the plan”. Each one points at something.
2. Link that thing: the page, the section, the message or the pull request.
3. Add one sentence with the part that matters here. Some readers can’t open the link, and pages move.
4. If it was only said aloud, write the decision down in the issue.

## An example

**Only for insiders**

> Turn on the new checkout for the first group, per the agreed plan.

**For whoever picks it up**

> Turn on the new checkout for the first group.
> Rollout plan, section “Groups” *(linked)*: 5% of customers in Austria, for one week.

The second issue can be done without opening the plan.
The link is there for the reasons and for the details that the sentence leaves out.

## When it fits

Use it when somebody would need outside knowledge to do the work right.

An issue that explains itself needs no links.
More links don’t make it better: five pages “for context” leave the reader searching again.

## Learn more

- [Writing good CL descriptions](https://google.github.io/eng-practices/review/developer/cl-descriptions.html), Google. Written for code changes, with the same advice: link the background, and put enough of it in the text.
- [Documenting architecture decisions](https://www.cognitect.com/blog/2011/11/15/documenting-architecture-decisions), Michael Nygard, 2011. What happens to people who meet a decision without its reason.
