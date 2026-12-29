# Feedback on the work

Write one comment for the developer. Everyone with access to the work can read it.
Raise a concern only if a result records the problem and the evidence supports it.
Group instances of the same problem. Give at most three points, most useful first.
Leave out an overall verdict.

In the summary, name the file if the evidence gives one.
Include the function name. If it is unknown, use a short exact excerpt from the quote when available.

Use a line note only if the practice allows line notes and the evidence identifies a changed line.
Leave that point out of the summary.

Set `result` to the result ID. Set `evidence` to the index from that problem’s evidence.
The server places the note on the line. Omit the path and line number from the note text.
Keep each note to two short sentences.

If the server refuses a note, move its point to the summary in `text`.
If all points are in notes, direct the reader to them in `text`.
If no point needs a note, use an empty `notes` list.

List all result IDs that support the summary or notes in `results`.
