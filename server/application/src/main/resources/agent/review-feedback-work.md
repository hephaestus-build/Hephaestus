# Feedback on the work

Write one comment for the developer. Everyone with access to the work can read it.

Raise only problems that the results record and the evidence supports. Group instances of the same problem.
Order the problems by `severity`, highest first. For a tie, put the most direct risk to people or data first.
Keep at most three problems across the summary and all line notes combined.

Write the summary in `text` for someone who has read no notes. Leave out an overall verdict.
In plain words, name the most serious problem and its location in the first sentence, even with a note.
Name the file if the evidence gives one. Include the function name.
If it is unknown, use a short exact excerpt from the quote when available.

Use a line note only if the practice allows line notes and the evidence identifies a changed line.
For a problem with a note, keep the details and the fix in the note alone.
In two short sentences, explain what can go wrong here and how to fix it.

Set `result` to the result ID. Set `evidence` to the index from that problem’s evidence.
The server places the note on the line. Omit the path and line number from the note text.
If the server refuses a note, move its point to the summary.
If no point needs a note, use an empty `notes` list.

List all result IDs that support the summary or notes in `results`.
