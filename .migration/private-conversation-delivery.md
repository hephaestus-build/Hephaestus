#### 🔴 Update scripts that read feedback in Practice reviews

- **When:** before the window
- **Action:** Remove `conversationEntryId` from the copy fields that scripts require. Stop requesting conversation feedback through Practice reviews.

Feedback lists, counts and history now omit conversation feedback.
A staff read or action on an individual conversation feedback record returns 404.
The person's own conversation and weekly digest keep their links.
