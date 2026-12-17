---
"hephaestus": minor
---

On your practice page, a card now stays while you can withdraw its copy on the work or put the copy back, also after newer feedback replaced it. Before, feedback that newer feedback about other work replaced could leave its copy on the first work with no card to take it back, and a chain of replacements could show the same copy on two cards. When the page cannot show the words of a card, for example because newer feedback replaced it before you answered it or your workspace stopped sending that practice's feedback to the page, the card shows only the work and **Copy on the work** under **All**. Its **Copy on the work** shows the state and the commands, not the words. A replaced card shows no answer buttons, and a card that only shows its copy is never new. When Hephaestus cannot put a copy back, any card of that copy stays 30 days more and says why.

**API clients:** `GET /workspaces/{workspaceSlug}/practices/feedback/practice-page` now returns cards with a `kind`. `FEEDBACK` and `REPLACED` cards are `PracticePageFeedback`, which now also carries `kind`. A `COPY_ONLY` card is `PracticePageCopyOnly`: it carries only `id`, `item`, `preparedAt` and `copy`, with no words, no problems and no answer.
