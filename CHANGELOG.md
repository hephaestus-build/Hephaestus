# Changelog

## 1.0.0-rc.26

### Minor Changes

- Practice reviews now show a team review's status, timing, cost and coverage, and none of what it found: its row and its page say "Only the team sees what this review found", show the work as Team work, and offer no cancel. A review of submitted work that was withdrawn, expired or removed says "Evidence no longer available" and shows no observations. The overview, timing and queue leave out a team review's observations and feedback, and filtering the list by practice never finds a team review. No team review exists yet, so nothing changes for workspace admins today.

  **API clients:** a review in `GET /practices/reviews`, `GET /practices/reviews/{reviewId}` and the answer of `POST /practices/reviews/{reviewId}/cancel` carries `contentState` (`SHOWN`, `HIDDEN` or `UNAVAILABLE`). Unless `contentState` is `SHOWN`, its `results` is `null` and its `practices` is empty. A client that reads `results` checks `contentState` first.

- Scans now show a team scan's status, timing and progress, and neither what it found nor who asked for it: its row and its page show the repository as Team work, show no counts, and say "Only the team sees what this review found". Its report, files, problems and SARIF export answer as for an unknown scan, and it offers no cancel, nor does a review batch that holds a team review. No team scan exists yet, so nothing changes for workspace admins today.

  **API clients:** a scan in `GET /practices/scans`, `GET /practices/scans/{scanId}`, `PATCH /practices/scans/{scanId}/status` and `POST /practices/scans` carries `contentState`, an open enum: a scan reads `SHOWN` or `HIDDEN`. Its `counts` is absent unless `contentState` is `SHOWN`, and a client treats a value it does not know as `HIDDEN`.

### Patch Changes

- The app now describes Hephaestus the same way everywhere: "An open-source AI mentor for learning through real project work. Get evidence-backed feedback on pull requests and issues." The sign-in page, the page description, the share preview and its card, and the installed app's description use it, and the About page says the same in a sentence.
- The Helm chart can add an OpenID Connect login provider at the server's first start, through `config.auth.oidcProviders`, with the client secret in the Secret as `OIDC_<ID>_CLIENT_SECRET`. No admin sign-in is needed to add it.
- A conversation no longer stores what a file read or a command returned as that tool's result. It keeps a short note of what was read or run, and when. A later question reads the file again for current data. A conversation that continues replays notes in place of the outputs that earlier releases stored.
- Disconnecting a sign-in account in User settings now asks you to sign in again when your last sign-in is not recent, as connecting one already does. A session someone else took over can no longer remove a way you sign in.
- While a data request erases a person, Hephaestus now stops a review that only its short-lived evidence copy links to that person. Before, such a review could keep running and call the model until the erasure finished.
- A person's data export now holds their own messages in the review discussions of their project teams, also after they leave a team. Nothing writes these messages yet, and the upgrade needs no action.
- The sign-in window and the browser extension's welcome card now say that AI writes the feedback and can make mistakes, as the sign-in page does.
- A person-data request now lists a person's editor host grants and approved pairing requests, and an erasure deletes them. The list leaves out the hashes of the pairing code and the grant token.
- The upgrade lets a project team own mentor work beside a person. A mentor source, request, event and attempt can now name a team, and a question that a member asks in a team's thread can be stored without a Slack binding. A team's deletion or its workspace's purge removes the team's rows, and a Slack disconnect keeps them. Every existing row stays a person's, and nothing writes a team row yet, so nothing changes for operators or people.
- The upgrade lets a mentor request answer a sealed review, for a person or a project team. A review's request names its review and records each outcome as a code, never as text, and the review's purge or retention removes it with its attempts. Nothing writes these rows yet, so nothing changes for operators or people.
- The upgrade lets a project team's review attempt run without a requester, and lets a mentor attempt record what it read as IDs and times, never as text. A team's attempts and these records are removed with their request, their team or their review. Nothing writes these rows yet, so nothing changes for operators or people.
- The mentor's record of what it read can now name a project team as the scope of a source, beside a person and a workspace. Nothing reads a team's sources this way yet, so nothing changes for operators or people.
- While a person's erasure is running or stopped and waiting to resume, migrated practice history that the erasure will delete stays hidden. Before, a stop between two erasure steps could show such a result without checking whose words it copied.
- Practice reviews and conversations can continue when a shell command times out and the sandbox refuses its stop signal. Capped searches keep the matches they captured before the stop.
- In Windows high contrast and other forced-colors modes, keyboard focus now shows on the "How it decides" and "Practice script" sections of a practice's definition.
- Hephaestus no longer keeps a second copy of the words that its answers showed for a piece of feedback. The upgrade clears the copies already stored, so the export for a data request no longer contains them, and once an answer is erased its words are gone from those copies too. Feedback that the 1.0 upgrade brought over from an earlier version keeps its words, because it has no answer to read them from. A self-service data export that was ready to download expires during the upgrade if it held such feedback, so you request a new one.

  The upgrade rolls, and you do not need to do anything.

- First practice review attempts keep their place in the queue when a model pool is busy. A retry uses its new ready time and leaves a model slot for the first measurement ahead of it.
- Practice reviews keep running when a bounded checkout search closes and the sandbox denies a stop signal.
- Hephaestus handles repeated stop refusals while closing context commands and review measurements. A review measurement that exits during shutdown can still upload its result. The sandbox waits for the active measurement to exit before reusing its workspace.
- The sign-in page now says, as the landing and About pages do, that feedback is about your work and not a score, that AI writes it and can make mistakes, and where to read who can see what.
- When the sign-in window opens, a screen reader reads that AI writes the feedback and can make mistakes.
- The Slack channel notices, both when Hephaestus becomes active in a channel and when you join one, now say that AI writes its feedback and answers and can make mistakes.
- A person-data request now counts a project team's guidance that rests on the person's submitted work, and a person-data erasure removes that guidance's text and keeps it as stale, also for guidance written after the preview. Nothing writes team guidance before a later release, and the upgrade needs no action.
- Removing a project team's guidance text now takes the team redaction lock, in one order. A version end, a deleted observation, a person-data erasure and a workspace purge first lock the versions and results they need, then take the lock, then change the guidance. A workspace deletion that meets a held lock fails with a conflict and can be retried. By then it has disconnected the workspace's integrations and erased their synced data; the rest of the workspace stays. A person-data erasure waits for the lock. The new `team_redaction_lock_wait_seconds` metric times their waits, and the `HephaestusTeamRedactionLockSlow` alert fires when one waits more than a minute. Nothing writes team guidance yet, and the upgrade needs no action.
- The server can read a project team's lasting guidance for one member. A member reads a guidance revision only if it was written after their current membership began, and only if every review it rests on was sealed after that. Otherwise the guidance shows as unavailable, with no text. Guidance whose evidence ended or went reads as stale. Nothing writes or shows team guidance yet, and the upgrade needs no action.
- A person-data request now counts a person's project team memberships and the team decisions that they recorded. Erasure deletes the memberships and removes the person from the decisions. Nothing writes these records yet, and the upgrade needs no action.
- A workspace has a new team mentoring setting, `teamMentorEnabled`, in its features API. It is off for every workspace, and nothing uses it yet. The upgrade adds its column and needs no action.
- The preview of a person-data request now counts the messages that a person wrote in the review discussions of their project teams. The erasure of those messages is now a registered step of the request. Nothing writes these messages yet, and the upgrade needs no action.
- A team discussion message can now rest only on a project team's submitted work: a review, an observation or a problem needs its submitted version beside it. When that version ends, the message loses its text. Nothing writes such a message yet, and the upgrade needs no action.
- The team decision form offers a template ("Try", "Why", "Look for in the next version") in place of a note drafted by Hephaestus, so every decision note is in a member's own words. The form asks for a note for every decision, and says so when the problem is gone before the decision is recorded. A review whose version is gone reads "Evidence no longer available" and does not say why. No page shows these yet.
- The server can now add a Hephaestus message to the review discussion of a project team, once for each request and in a fixed order. Nothing calls this yet, so no message appears, and the upgrade needs no action.
- The database gains one lock for removing a project team's message and guidance text, so that concurrent removals wait for each other instead of deadlocking. Nothing takes it yet, and the upgrade needs no action.
- Removing a team project or its work, or ending a membership, now takes submitted versions in a fixed order, so it cannot deadlock with a change that holds several of them. A claimed account now joins each moved team project at the time of the claim. A person erasure now leaves a held workspace row for a later pass. An erasure that meets other rows of a running workspace purge can still stop, as before. Nothing writes these records yet, and the upgrade needs no action.
- A person-data request now counts what a person submitted as a project team's work. Erasure ends those versions and removes the person and the titles, and the captured work and notes go with them. Nothing writes these records yet, and the upgrade needs no action.
- A team review now gets its review discussion when it seals, while its submitted version is still available. No release creates team reviews yet, so the upgrade shows no change and needs no action.
- An erasure recovery can now remove a team project or a team member again after a database restore, and the audit trail knows changes to team projects. Nothing writes either yet, and the upgrade needs no action.

## 1.0.0-rc.25

### Minor Changes

- People can sign in through an OpenID Connect login provider, such as a university's single sign-on. Hephaestus keys each person on the provider's issuer and subject and never joins accounts by email. Upgrade to this release only from the release before it, and add an OpenID Connect provider only after every server runs this release.
- Instance admins can add an OpenID Connect login provider under Login providers: enter its issuer, and the dialog shows the redirect URI and client settings to register. The sign-in page offers "Continue with" the provider's name and tells people who already have an account to connect it in Settings, where they can connect and disconnect it.

### Patch Changes

- When an erasure or a disconnect deletes the practice results behind lasting advice, every Hephaestus answer that read that advice is erased in the same step, with the answers that build on it. When the advice ends because its results reach their retention, the answers stay. Lasting advice still stays off in every workspace by default.
- When Hephaestus erases one of its answers, for example in a person's erasure, when conversation history expires, or when Slack is removed, Hephaestus's feedback history and later self-service data exports no longer show the words of the feedback that the answer showed. A self-service data export that was ready to download before the erasure expires, so you request a new one. The feedback still shows as delivered.

  The upgrade rolls, and you do not need to do anything.

- When a review's composition ends, Hephaestus now stops a repair whose retries are spent, or resumes a repair that waits for the composition. It also removes the inputs that it kept for the composition, unless a repair still waits for them or they hold the composition's record of tool calls. That record stays until the inputs expire. Before, this step ran after the end committed but without a transaction of its own, so it failed each time and logged "Could not remove original composition inputs".
- When a submitted team version ends, the hourly cleanup job now also clears what could still quote it: the stored output of its review jobs, and staged candidates with their copied evidence. Nothing submits team work yet.
- An hourly job deletes the review results of a submitted team version that was withdrawn, erased or expired, with the feedback and advice that rest on them. A review of another version no longer reuses a result of submitted work. Nothing submits team work yet.
- A person's erasure, and a person's own account deletion, no longer stop for good when an answer that showed feedback about them stopped, failed or was not confirmed. Hephaestus erases its own answer. When the answer was a Slack reply that may hold the feedback, the erasure preview lists it as a copy outside Hephaestus, and the erasure waits for an administrator to confirm its removal.
- The landing page now starts with what you can do: get feedback on pull requests and issues, see what it is based on, and decide what to try next. The landing page and the About page also say that feedback is about your work, without scores, grades or ranks, and that AI writes it and can make mistakes, with a link to who can see what. The product feature list now says that a workspace admin approves each feedback comment by default and that each member chooses which AI handles their reviews and answers.
- The landing page now says what an instance admin can export: the security log of sign-ins and, if you allowed research use, a research dataset under a code instead of your name. It no longer says that instance admins cannot download your data, or suggests that workspace admins can be shown names.
- The landing page no longer says that a workspace owner can let admins see who practice results are about, or that an instance admin can export your conversation with Hephaestus. Workspace admins see practice results, problems and feedback with no names. Instance admins see a question of your conversation only when you share it with support.
- Prepares a completed review to hand its results to the mentor without starting the earlier feedback composition. Nothing selects the mentor yet, so every review produces its feedback as before.
- Each completed review now records which part of Hephaestus acts on its results, and keeps that choice for later attempts of the same review. Every review still produces its feedback as before. The new choice stays off, and only a staging test environment turns it on.
- The personal mentor now records one try at answering for each version of a question, with a time limit that the question's own deadline caps. Nothing runs these tries yet, so nothing changes for operators or people.
- The personal mentor can now take a queued try at answering under a lease that another server cannot take at the same time, and take it again once the lease lapses. One person runs at most two tries at once, and background work never takes the one a question needs. Nothing calls this yet, so nothing changes for operators or people.
- The personal mentor can now check, before each model call, that a try at answering still holds its lease on the route it was given, that the question was not stopped or edited, that the person's access still holds, and that Slack proved the asker moments before. It can also extend a running lease up to the try's time limit. Nothing calls this yet, so nothing changes for operators or people.
- The personal mentor can now record a Stop from the person who asked. A Stop ends an unanswered question, and it also keeps an answer that is not yet sent from being sent. No Slack or app route uses the mentor yet, so nothing changes for operators or people.
- A person-data erasure now deletes a developer's lasting advice: its entries, revisions, observation references and the decision of each review, also advice written after the preview. The erasure's records list them without the advice text.
- The landing page, its title and its share card now call Hephaestus an open-source AI mentor for learning through real project work, with software engineering first. The sign-in page says what Hephaestus is, and the About page shows the tagline. The Chrome extension's description no longer repeats the old category.
- The release history on the instance overview no longer shows a false rollback when an older server restarts during a rolling update.
  On Kubernetes, each rollout of the server now appears once, with the revision that Kubernetes gave it. A rollback through `helm rollback` or `kubectl rollout undo` is a new revision, so it appears as the newest entry, even when it runs an earlier release.
  The server reads its revision with `get` on Pods and ReplicaSets in the release namespace. The chart grants this read-only access when it gives the server the Kubernetes API: with sandboxes, with backups, or with `networkPolicy.kubernetesApi` alone.
  Without the Kubernetes API, each server start appears as one entry without a revision.
  The server reads its revision when it becomes ready and then every minute. An entry can appear up to a minute late, and a revision that no server read is missing, which leaves a gap in the revisions.
  The history starts with this release: entries that earlier releases recorded stay in the database but are no longer shown.
- A Slack disconnect, or the erasure of a Slack channel that Hephaestus collected messages from, now also erases the Hephaestus answers that used the erased Slack messages, and the answers that build on them. As with a person's erasure, this includes every answer written after a file read in the same conversation and its threads. Removing a channel that never activated keeps every answer. When a disconnect deletes the practice results behind feedback that Hephaestus showed in a conversation, the answers that showed it are erased too, unless the results only reached their retention. A person's erasure of Outline content also erases the later answers that read an erased copy.
- A review of a submitted team version now compares its problems only with the version that the review before it read, and only while that version is still available. Nothing submits team work yet.
- A review of a submitted team version that has ended now stores nothing new about it: no result and no staged candidate. Its open practices end as "The submitted version that it reviewed is no longer available." Nothing submits team work yet.
- The database gains storage for the lasting guidance that a team project receives about its submitted work. A guidance revision loses its text when the submitted version or the observation behind it ends or is deleted. Nothing writes it yet, and the upgrade needs no action.
- No change for people yet: nothing creates team reviews. A new optional setting, `hephaestus.practice-review.team-ai.proof-workspace-ids`, lists the workspaces whose team work may reach an AI model, for a proof with synthetic data only. It is empty by default, and the server warns at startup while it is set. The checks that read it at each model call follow before anything creates team work.
- In a team's review discussion, a Hephaestus message whose choice was about a problem that was then deleted is hidden. It shows one line saying that something it rests on is no longer available, with no options and no way to record a decision, like any message whose source is gone. No page shows team choices yet.
- The database gains storage for the decisions that a team project records about the observations of its submitted work. Nothing writes it yet, and the upgrade needs no action.
- The database gains storage for the citable parts of work that a team project submits, and for the note sent with it. Nothing writes them yet, and the upgrade needs no action.
- The database gains a record of how the feedback of a project team's review ended: delivered, or withheld with a reason code. Nothing writes it yet, and the upgrade needs no action.
- Writing to a project team and deleting that team at the same moment no longer deadlock in the database. Nothing writes team work yet, and the upgrade needs no action.
- When something that a mentor message in a project team's review discussion rests on is erased, withdrawn or deleted, the database now empties that message. Nothing writes these messages yet, and the upgrade needs no action.
- The database gains storage for what a mentor message in a project team's review discussion rests on. Nothing writes it yet, and the upgrade needs no action.
- The database gains storage for the review discussions of a project team. Nothing writes them yet, and the upgrade needs no action.
- The database gains storage that links the observations of a team project's submitted work to the team. Nothing writes it yet, and the upgrade needs no action.
- An hourly job now ends submitted team work past its expiry date and deletes its content. Nothing submits team work yet. The privacy-job alerts also watch the new job, `team_version_expiry`.
- The erasure recovery manifest can withdraw submitted team work again after a database restore, with the optional lists `teamVersionWithdrawals` and `workspaceDepartures`. Nothing submits team work yet, so existing manifests stay valid. Recovery now stops on a manifest that has a fraction where it expects a whole number, such as an account ID, instead of cutting it off.

## 1.0.0-rc.24

### Minor Changes

- Staff no longer see a person's private content in Hephaestus.
  Instance admins no longer have **View as user** or the download of a person's data.
  **Per-person results for admins** is removed, so workspace admins see practice results without names.
  A workspace admin still sees the reason for a disagreement, for 30 days, to correct the result.

  To get help, a person selects **Share with support** on one question of their conversation and shares it with one instance admin.
  The admin reads exactly what the person previewed, for 7 days, and the person can revoke the share and sees each read.
  Without the messages, the share shows only how Hephaestus handled the question, with the run ID for the server logs.
  An access request is answered outside Hephaestus for now. A later release delivers the records to the person's own data exports.

  **Operators:** Move scripts off the removed View as user, person-data export and per-person results routes. Remove the overrides `HEPHAESTUS_AUTH_RATE_LIMIT_USER_VIEW_CAPACITY` and `HEPHAESTUS_AUTH_RATE_LIMIT_USER_VIEW_PERIOD`, which the server no longer reads.

### Patch Changes

- Feedback on your work no longer states a count that its evidence does not show. When a written comment would state a number, such as "13 of 17 commit subjects", that none of the quoted evidence contains, Hephaestus asks for the comment again without that number. Numbers in quoted code and references such as #5 stay.
- When you erase a person, Hephaestus now also removes its answers in a teammate's conversation that may repeat feedback about that person. This includes a later answer in the same reply, an answer that built on the reply, and a Slack reply that Silent Mode kept in Hephaestus.
- The database gains storage for editor host pairing and team grants. Nothing writes it yet, and the upgrade needs no action.
- Prepares the mentor to receive completed pull and merge request reviews for the person who wrote the work. Nothing uses it yet, so reviews and their feedback work as before.
- The personal mentor can now record a new question for the asker's account. No Slack or app route uses it yet: every route stays on the current conversation path, so nothing changes for operators or people. No route turns on before the release that adds the mentor's records to person export and erasure.
- The personal mentor can now record an edit or a deletion of a question it holds: a newer edit raises the question's version, and a deletion stops it. No Slack or app route uses it yet, so nothing changes for operators or people. No route turns on before the release that adds the mentor's records to person export and erasure.
- The upgrade adds three empty tables for the personal mentor's intake. Each row belongs to one account, and PostgreSQL row-level security limits it to that account. Nothing writes them yet, so nothing changes for operators or people. A workspace purge and a Slack disconnect already erase them. Person export and erasure include them from the next release on, before anything writes them.
- The agent image runs Node.js 24.22.3, and Hephaestus builds with it. This Node.js security release fixes vulnerabilities in 24.22.2.
- This release prepares sign-in through an OpenID Connect provider, which the next release adds. It can read such a provider and its connected accounts, so you can upgrade to the next release, and roll back from it, without stopping the server. You cannot add an OpenID Connect provider yet.
- During a rolling release, an instance admin can confirm a person erasure on any server, also when a server of the newer release made the preview. Before, a server of the older release refused the confirmation with "The preview scope changed".
- A person erasure no longer stops when a rolling release adds a person-data store. A server of the older release leaves the request for one of the newer release, and a server of the newer release finishes it. The new `HephaestusPersonErasureDeferred` alert fires if an erasure keeps waiting for an hour, for example when no running server knows its stores.
- The database gains the storage for personal AI conversations of accounts with no workspace: a model for each data-handling tier, two monthly caps for the instance's personal purse, and the paying account on each usage record. Nothing uses it yet. Personal AI stays off until an instance admin sets a model and both caps in a later release.
- Each read of practice standings, the practice profile overview and its review list pins a piece of work once for its freshness, instead of again when it reads the work's sources.
- The mentor can now write lasting advice on a developer's private Practice Profile, but only in a workspace that `hephaestus.practices.advice.writable-workspace-ids` lists. The list is empty by default, so no workspace writes advice. Do not list a production workspace yet: a later release turns advice on, after person-data requests and erasure cover it.
- The database gains storage for team projects and their members. Nothing writes it yet, and the upgrade needs no action.
- Start the next practice review when its model pool has free slots. A wide review can work through its practices in waves.
- The review API now states the one stage of every item review, from queued to ready, partly checked, withheld, failed or stopped, with no percentage or time estimate.
- The database gains storage for review setups, which name the practices, the kind of work and the readers of a review. Nothing writes them yet, and the upgrade needs no action.
- Each read of practice standings, the practice profile overview and its review list checks whether a piece of work is readable once, instead of again in each part of the read.
- Stop a stalled practice program when the review watchdog fires so other practices can run and the review can retry. The sandbox log names the program host's last step with a fixed code.
- The app can now show the form where a team project member records a team decision, with one note in their own words and a draft note from Hephaestus to start from. Nothing is recorded until the member selects Record, and a draft never replaces the member's own words for good. No page shows the form yet.
- The app can now show a team project's decisions: one current record per problem, open, acted on or dismissed, with the note and who recorded it and when. No page shows them yet, so nothing changes for operators or people.
- The app can now show a review discussion for a team project: each member's message under their own name, and Hephaestus's messages with the places in the work they cite and what Hephaestus used. No page shows it yet, so nothing changes for operators or people.
- The app can now show who reads what is sent from a message field, only you or your team, and keeps a separate unsent draft for each. It can also list a team project's reviews, each with its review discussion, and say when a reviewed version is gone. No page shows these yet.
- Workspace admins can now be shown their team projects: each team with its members and counts, never its content. They can create one and add or remove its members from the workspace's members. No page shows it yet, so nothing changes for operators or people.
- Workspace admins can now be asked to confirm removing a team project. The confirmation says that every member loses access at once, that every version the team sent is withdrawn, and that this cannot be undone. A change that was not saved says so on its team. No page shows it yet.
- The database gains storage for the content of work that a team project submits. Nothing writes it yet, and the upgrade needs no action.
- The database gains storage for the work that a team project submits, as items with versions. Nothing writes it yet, and the upgrade needs no action.

## 1.0.0-rc.23

### Minor Changes

- Your personal goal belongs to your account, including before you join a project. You can edit it or forget it. Your account export includes the current goal.

  For erasure recovery, use the version 5 manifest to reapply personal goal deletions after a restore.

- When you delete a message in a conversation with Hephaestus, its later answers that used the message are erased too, also when Hephaestus found the message through a search or through an earlier answer. Hephaestus never brings the deleted words back into a later answer. Answers from before this release stay in your conversation and your data export, but Hephaestus does not read them again, so it may not remember earlier parts of a conversation after the upgrade.
- Each answer in Ask Hephaestus now has **What Hephaestus used**. Open it to see whether the answer links to observations or feedback, which documents about your work it read, how many repositories, files, commands and searches it used, and what it could not open. Hephaestus builds the list from what the answer's turn recorded. The list names no tool, file path, repository or internal ID, and it says so when an answer recorded nothing.

### Patch Changes

- Each read of practice standings, the practice profile overview and its review list decides a contributor's consent once, instead of once for each record source of their work. A withdrawal takes effect on the next read.
- A model call whose connection closes before it starts now ends with its own reason and frees its model capacity. Before, such a call reported a provider failure and held a capacity slot until its lease ran out. Deleting a message while Hephaestus was about to answer could show this as a provider failure.
- Each read of practice standings, the practice profile overview and its review list now sees one moment of the database, and checks a pull request's repository once instead of once for each source. A read that takes longer than 30 seconds now ends with an error instead of returning late.
- The database gains the tables for lasting advice on a developer's private Practice Profile. Nothing writes or reads advice yet. The next release adds these tables to person-data requests and erasure, before any release writes advice. So an erasure that runs during a rolling upgrade completes on every replica.
- Advice on a developer's private Practice Profile now lasts no longer than its evidence. An erasure, a source withdrawal and the result retention remove the text of any advice that a deleted practice result is behind, in the transaction that deletes the result. A workspace purge deletes the workspace's advice first. Nothing writes advice yet.
- Practice pages load faster. Checking a contributor's consent now reads the identity providers once, instead of again for each check.
- Practice review retries free shared model capacity for practices they already finished, so other reviews can start sooner.
- Practice review stall logs identify the runner step that was in progress.
- A pull or merge request review now always keeps its results when its copy for the work place cannot be prepared. Before, a copy whose inputs could not be read undid the whole review, and a second seal of the same review that raced the first could fail. Operators can see each decision in `agent_job_work_place_handoff_total`, and the new `HephaestusWorkPlaceHandoffFailing` alert fires when a copy fails. Feedback on the work still reaches developers as before.
- When a pull or merge request review completes, Hephaestus now keeps a scoped copy of it for at most two hours. The copy holds the review's public results and the parts of the work they cite. This prepares feedback on the work that never reads private data. Nothing posts from the copy yet, and feedback on the work reaches developers as before. Account erasure deletes the copy with the review's other inputs, and the regular review-data cleanup removes it once it expires.

## 1.0.0-rc.22

### Minor Changes

- Erasure recovery clears forgotten goals and withdraws the related ready exports before the server opens access.

  **Operators:** Convert retained erasure recovery manifests to version 5 before using them with the upgraded server.

### Patch Changes

- Release model capacity sooner when a provider keeps a practice review stream open without sending an answer. The review records a provider outage and can retry without spending a review attempt.
- Prepare owner-only storage for personal goals.
- Deleting a conversation message or reaching its retention limit stops replies that could still use it and clears their partial answers.
- After you remove a conversation message, Hephaestus stops using that text in later replies, including text from thread previews.

## 1.0.0-rc.21

### Patch Changes

- Start queued practice reviews without scanning unrelated commit attribution. Large repositories no longer slow down an identity check for a single review.
- Commit link correction continues past paused credentials. When another active connection can read the same repository, the job uses it to answer deferred emails.
- A conversation sandbox cannot restart an attempt by handing it off after its deadline. The run keeps its deadline outcome.
- When GitLab confirms a deleted project is no longer publicly accessible, its retained activity stops appearing on all public workspace pages that monitored it.
- A delayed GitHub or GitLab response can no longer mark a repository available again after a newer check finds that access is gone. Public activity waits for a fresh confirmation of access.

  Private repositories on different provider instances can refresh at the same time, even when they share a native ID. Public activity measures confirmation age with the database clock.

  Public activity requires a public confirmation from the workspace's own GitHub or GitLab connection. A private answer closes public activity in every workspace that monitors the repository. A delayed answer cannot restore an old path after a newer rename.

  After the upgrade, each repository returns to its workspace's public page when the next metadata sync confirms that it is public.

- Prepare the authorization contract for new app and Slack mentor requests.
- The practice profile overview loads faster. Hephaestus checks each piece of work once per page read, even when the overview asks about it for several reasons.
- The item event trace records that a review already started when its occasion is replayed after the repository leaves the workspace.
- Fleet claims for weekly digests skip the cleanup scan for erased digests. The background reaper still clears queued digests left by older releases.
- Feedback updates use the same visibility rules for the old and new state when deciding whether to expire a ready account export.
- Hephaestus defers Slack posts during a recorded posting rate limit and checks delivery admission again on the next attempt.

## 1.0.0-rc.20

### Minor Changes

- Erasing an Outline contributor by provider instance and user ID now covers every team on that instance.
  Hephaestus stops reading the affected documents when erasure starts.
  Erasure hides their titles in the item directory and removes their local document data.
  It redacts context copies and their answers by Outline instance and team.
  If the saved selection misses a document or a relevant copy has no source key, erasure stops.
  A request that spans providers waits for the Slack and SCM copies too.
  **Operators:** Use a stopped upgrade when you install this release.
- With PostgreSQL metrics on, see which statements take the most time alongside connections, locks, dead rows, replica lag and database size.
- Get a warning when the practice profile overview, reviews list, or standings are slow, even if the rest of the API is fast.
- A review that its model pool cannot take when it starts now gives its sandbox back at once. It waits a minute with the hold `model_pool` in `agent_run_runs` and spends no attempt, and it gets a new sandbox once the pool admits it. Before, its sandbox stayed and asked for the review again and again, and it kept the place of other reviews of the same pool. A review with more practices than its pool can serve at once now measures them in waves of that size.

  Failed durable server work, such as an email or an account export, now waits longer between its attempts: 5 minutes after the first failure, doubling up to one hour. Its ten attempts in all, the first included, span about six hours, also when several servers run. Before, two servers could spend all ten attempts in about 25 minutes, so a short outage could exhaust work that would have recovered. `event_publications_exhausted` now counts exhausted work at once, and no longer counts a last attempt that still runs.

  Commit link correction no longer spends an email's attempts while GitHub or GitLab throttles it. A rate limit, a secondary limit or GitHub's abuse detection now makes the email wait, also when GitHub answers it with HTTP 200, and it ends unanswered only after five real misses. The email waits until the provider's reset, from five minutes to two hours, on every server. Other repositories that use the throttled credential also wait. Replacing the credential lets correction resume on the next run. `commit_identity_resolutions_total` counts these emails as `deferred`. Before, a throttle during a recovery could end commits that GitHub can read as unanswered, and one throttled repository could hold up all others. **Correct commit links** now asks again only for the GitHub emails of the affected window, with a preview and a transaction.

  **Operators:** stop every role for this upgrade, because a server of the previous release cannot read the new hold.

- See review attempt duration, queue age and practice counts together. Get a warning when an attempt has eligible practices and evaluates none.

### Patch Changes

- Keep practice reviews available when a sandbox's request for work times out. A late claim rolls back, so the review can start without waiting for an unused lease to expire.
- Commit link correction honors provider deadlines up to 24 hours and pauses a throttled credential even when the provider answered every email in the batch.
- GitLab events that repeat a recorded version now show why they were withheld. They report the duplicate version even when the earlier event started no review.
- Hephaestus uses its full name in conversation instructions and documentation.
- Practice reviews that finish composing after a measurement fails now report the execution failure. The review keeps any results it already accepted.
- The practice profile and its review list load faster. Hephaestus now checks each piece of work once for all the practices that cite it, and skips the check for results that a newer review already replaced.
- Retry an open practice review occasion from the item event ledger. Repeated offers no longer build up copies in the event publication registry.
- Practice pages that show feedback on GitHub and GitLab work load faster. When Hephaestus checks whether a pull request's sources are still current, it verifies the pull request and its repository access once for all of the sources.
- Result lists read review records only from the current workspace.
- Hephaestus now checks admission for every Slack message post at the point of sending.

## 1.0.0-rc.19

### Patch Changes

- A data export no longer keeps conversation messages or feedback that were deleted or changed after it was ready. When one of your conversation messages or feedback you received is deleted or edited, for example by another person's data erasure, or when that feedback or one of its posted comments is withdrawn, your ready download expires and you can request a new export. The upgrade expires the downloads that are ready at that time.
- Your Practice page and the review problems list open faster. Hephaestus shares repository and contributor lookups across the work on each page. It still checks current repository access for each work item and applies the erasure and consent checks before showing feedback.
- Hephaestus no longer starts questions or weekly digests after their start window has passed, including when a database migration ends. A weekly digest's cutoff follows local daylight saving time and stays fixed even if enqueueing takes longer than expected. Digests queued by earlier replicas during a rolling upgrade keep their scheduled cutoff. An overdue digest ends even while questions are waiting.

  Questions and weekly digests get their full work time after a sandbox leases them. PostgreSQL time also determines whether a weekly digest can start.

- A review occasion whose original work Hephaestus can no longer read no longer retries without end. It ends withheld with "The original work for this event is unavailable". Before, each such occasion left its event publication incomplete, so `HephaestusEventPublicationsOverdue` fired for `ItemEventReviewListener` and the backlog grew every hour. A removed item ends the same way, with its own reason. A pull request whose repository the workspace no longer monitors ends as not visible, never as removed work. A capture failure that can still pass stays retryable.

  After the upgrade:

  1. The server completes the stuck publications that still have attempts left. Each run sends up to 50 of them again, within the in-flight limit, and runs are five minutes apart. At full throughput, 4,000 publications take about seven hours. That is an estimate, not a guarantee.
  2. Publications that used all ten attempts are exhausted, and the server does not retry them. Replay them with [Replay exhausted durable work](https://docs.hephaestus.build/admin/production-operations-runbook#replay-exhausted-durable-work) for `ItemEventReviewListener`.
  3. Check that `event_publications_overdue` and `event_publications_exhausted` for the listener are 0. Also check that no `ItemEventRecorded` row in `event_publication` stays incomplete.

  Do not delete rows from `event_publication`.

- Practice reviews can record results when the sandbox blocks signals between the runner and its practice scripts.
  A script that leaves a timer running after it returns no longer holds up the review.
- Hephaestus withdraws a pending Slack reply if you delete its question before the send is authorized.
  After a backup restore, replaying a Slack channel erasure removes tool results that copied channel content while the Slack deletion event was in transit.
  Replaying a channel erasure also preserves data collected under consent granted after the erasure.
  Update your Slack app manifest to receive deletion events for private channels.

## 1.0.0-rc.17

### Minor Changes

- A review whose capture copied the words of many people no longer fails at its inputs on every retry.

  **Operators:** before the window, complete every person data erasure that is still erasing or failed; the migration stops and names each one otherwise. Then stop every role, run the migration, and start the new release. Keep the final restore point that you take while the server is stopped, because a rollback needs it. If the migration stops on an erasure, follow the recovery in the migration guide: never restore a backup from before the window. Each copied person is now kept as one row beside the review item, so a capture records every one of them. A review that failed this way and still has retries left succeeds on its next retry. A review that used all its retries before the upgrade has ended. Its work is reviewed again at its next occasion, or when someone requests a review of it. Erasure and export find a person's copies by their exact provider identity. A preview made before the upgrade is refused: create a new one.

- Practice feedback can reach a merged GitLab merge request after its source branch is deleted. If an open merge request loses its source branch, the review details show why feedback was withheld.

  **Operators:** Stop every runtime role before you upgrade. The new delivery reason requires all roles to use the new version.

- Instance admins can now connect an MCP client, such as Claude Code, to a workspace that they administer as an admin or owner. Where the instance requires a passkey from its instance admins, the consent page asks for a passkey confirmation first, as for any workspace admin under a passkey policy. The client does only the workspace admin work that the admin approved, in that one workspace, and never acts as an instance admin. The consent page no longer refuses instance admins. The REST API refuses MCP client tokens in every configuration.
- Each practice now has an identity that stays the same across catalog edits and workspaces. A practice from the catalog means the same thing in every workspace that adopts it, and an edit that changes what it judges starts a new comparability class. The practice API returns the identity and whether it is portable. The upgrade gives existing practice versions their identity from the bundled catalog.

  **Operators:** Stop every role before this upgrade. Follow **Stop every role before practice versions get their identity** in the upgrade guide.

- You can read Hephaestus in numbers at `/usage`: the totals of this server for each released half-year, with no sign-in. It shows workspaces, developers whose work was reviewed, reviewed work, practice reviews and practice feedback delivered, each with a definition, and a small bar for each half-year. It names no person and no workspace. Figures are rounded down, a half-year shows figures only if at least 5 workspaces and 5 developers took part, and a hidden figure reads "Not published". While the page is on, the footer links it. Instance admins turn it on or off under **Instance settings → Hephaestus in numbers**.

### Patch Changes

- The public pages now explain when practice feedback can reach you, how to turn off use of your Slack channel messages, and when an instance admin can export your Hephaestus conversation.
- The Helm chart describes Hephaestus as the open-source AI mentor for software engineering practices.
- The Slack app home, the Slack app manifest and the Chrome extension now introduce Hephaestus as the AI mentor for software engineering practices. To show the new description in an existing Slack app, copy the two descriptions from the current manifest into the app settings, as Connect Slack describes. This is optional.
- Hephaestus now introduces itself as the open-source AI mentor for software engineering practices, with the tagline _Get better at the work you already do._ The start page, the About page, link previews and the installed app say what it does: it checks your work against your team's practices, says what to improve and why when your work gives it grounds, and stays silent when it does not. The start page also answers who sees your feedback.
- Practice reviews can continue when a result check times out. The sandbox log names the check that caused the refusal.
- Commit link correction no longer stalls on one commit that GitHub cannot read. GitHub answers a batch of up to 50 commits at once. When it could not read one of them, for example a commit that a force-push removed, all the answers of the batch were dropped, and the emails of that repository left the queue as unanswered after 5 attempts. Now only that commit goes without an answer, and the server logs a warning that counts it. The upgrade needs no action. To link the commits of emails that already ended unanswered, ask again for them, as **Correct commit links** → **Ask again after an upgrade from 1.0.0-rc.16 or earlier** describes.
- Durable server work that fails the same way every time no longer retries for ever. The server now retries a failed email, account export or other durable work at most ten times. After that, the work stays recorded and the new alert `HephaestusEventPublicationsExhausted` names its listener. The production operations runbook shows how to replay it after the cause is fixed. Before, one failure that never recovered could grow to thousands of retries and delay the retries of all other work.
- Signed webhooks that Hephaestus does not handle no longer fill the inbox. The server reports extra and missing GitHub App subscriptions. In the App's **Subscribe to events** settings, uncheck unused events such as Workflow job and Check run so GitHub's delivery list leaves room for failed deliveries that need recovery.
- Hephaestus now describes itself the same way everywhere: an AI mentor that helps software developers grow in the engineering practices their team values. The start page, the About page, link previews and the Slack app say how it reads your work, gives feedback on your team's practices and helps you take the next step. A new answer on the start page says who Hephaestus is for.

  Operators with an existing Slack app copy its two descriptions from the current manifest, as **Connect Slack** describes. No new scope or reinstall is needed.

- Pages open sooner on a fresh load: the page downloads its code while Hephaestus checks your sign-in and workspace access, not after.
- A practice that needs many model calls on a large change no longer stops early with the reason budget. Its input-token budget (`PRACTICE_REVIEW_PRACTICE_INPUT_TOKENS`) now counts only what its calls read anew: the uncached prompt and the prompt written to the cache. A call no longer pays again for the part of the conversation that earlier calls already sent. A practice that keeps rereading large files still spends its budget. The limit on one review attempt counts the same way.
- Your Practice page opens faster when you have a long history of reviews. To decide whether later work closed a card, the page now checks only reviews that the work itself started, because a review that you asked for never closes a card. Before, it rechecked the sources behind every review since your oldest card.
- Practice standings and the practice profile overview open faster. They now check the custody of every review in their look-back in one batch, instead of one locked read per review.
- Reviews no longer all run out of time together when the review model is busy. A review that checks several practices now counts as one model call per practice when a model pool decides whether it can take another review. So a pool starts only the reviews that it can serve, and each one finishes its practices. Before, a pool took a new review as soon as no call waited, so reviews of six practices filled it far past its limit, and each one ended with no practice result.
- The database migration now also stops when a Hephaestus database login can reach the `TEMPORARY` privilege by switching to another role with `SET ROLE` and inheriting it from there. The earlier check followed each kind of role membership on its own and missed this path. If your database grants such a path, for example through a custom group, the migration names the problem: remove that grant and run the migration again. A default installation needs no action.
- The workspace practice overview and its tiles open in large workspaces again. Before, a workspace with a few hundred reviews in the window got a server error on both pages, because the workspace isolation check ran out of stack on the long list of reviews that the pages look up. Other reads that look up many records by their keys had the same limit and no longer fail.

## 1.0.0-rc.16

### Minor Changes

- PostgreSQL restricts each data export to the account that requested it.

  **Operators:** Stop every role before this upgrade. Follow **Stop every role before enabling person row-level security** in the upgrade guide.

- When someone leaves a workspace or loses a role, an answer or a review that is running there also stops before its next model call. No more of the work goes to the model under the old access. `llm_proxy_refused_total` counts these calls with `refusal="authority_changed"`, and `authority_refused_total` with `boundary="model_dispatch"`.
- When someone leaves a workspace or loses a role, an answer or a review that is running there stops before it reads anything more, and says that access changed. Work that started under the old access no longer goes on under it.

  **Operators:** Stop every role before this upgrade. Follow **Stop every role before the authorization recheck** in the upgrade guide.

- The upgrade records on each existing conversation message and turn the account that owns its conversation.

  **Operators:** Stop every role before this upgrade. Follow **Stop every role before conversation rows record their account** in the upgrade guide.

- The feedback review shows every piece of feedback for a developer's conversation as **In conversation**. To locate it, the review no longer reads the developer's conversation, so the location label no longer says whether the feedback was raised in the app or in Slack, or whether it was raised yet. The delivery state stays. The counts of where feedback goes, and the **Where** filter, now have one conversation row instead of three.

  API clients: the `location` filter of `GET /workspaces/{workspaceSlug}/practices/reviews/feedback`, `…/feedback/locations` and `…/feedback/reasons` accepts `CONVERSATION` in place of `APP`, `SLACK` and `NEXT_CONVERSATION`. The `location` of a review feedback response uses the same single value.

- Host firewall alerts report policy drift and a stopped policy check when you install the firewall status timer and scrape the host with node_exporter.
  Mark enrolled scrape targets to also receive an alert when an available exporter omits the policy metrics.

  The firewall policy check reports drift when an enabled netfilter-persistent service has a saved IPv4 or IPv6 rules snapshot.
  It also checks that the public IPv4 interface uses strict reverse-path filtering.

- Apply a declared UFW policy from the admin VPN with a ten-minute confirmation window.
  The script refuses changes when conflicting rules would survive a UFW reset.
  Install the boot recovery service so an interrupted change keeps the emergency firewall active across a reboot.
  Save strict reverse-path filtering for the IPv4 default-route interface before you apply the policy.
- API clients can read codes for conversation refusals and progress. Clients can use the accompanying text when they do not know a code.

  Generated API clients read the integration family as a string. Existing family codes stay the same.

- The practice review API uses `person` for the person a review concerns. Update clients to send `personId` and read `person` in review responses. Practice groups and workspace practice counts also use the new names. Person-data exports use `person_account_id` for the renamed account fields.

  **Operators:** Stop every role for the 1.0 upgrade. Update clients that use the practice review, practice group, or workspace practice overview API.

- Ship privacy facts to an optional S3-compatible journal bucket before confirming the change. The journal uses the PostgreSQL backup bucket by default when chart backups are on. Set a separate journal credential and grant access only to the journal prefix. An erasure puts the person's data on hold until the journal copy is confirmed.

  **Operators:** If you use the journal bucket, create its credential Secret and use the stopped upgrade procedure.

- The instance database records privacy facts for erasure recovery, including when someone withdraws Slack channel-message consent. The backup job reports its oldest recovery point. When the report is missing or stale, the journal keeps every fact until a new report arrives.

  **Operators:** If the chart manages your backups, rerun the release key setup with backups enabled to add the backup reporter password. See [privacy journal retention](https://docs.hephaestus.build/admin/upgrade-notes/privacy-journal).

- Operators can publish Hephaestus in numbers: the totals of their instance for each closed half-year, at `GET /api/public/usage`, with no sign-in. It shows workspaces, developers whose work was reviewed, reviewed work, practice reviews, and practice feedback delivered. Each figure is rounded down, and a half-year shows figures only if at least 5 workspaces and 5 developers took part. It is off by default. Set `config.publicUsage.enabled`, or turn it on with `PUT /api/admin/settings/public-usage`. The first release covers every closed half-year since the first practice review. An instance admin can withdraw a released half-year or one of its figures for good. The reads have their own rate limit, 60 each minute by default (`HEPHAESTUS_RATE_LIMIT_PUBLIC_USAGE_CAPACITY`, `HEPHAESTUS_RATE_LIMIT_PUBLIC_USAGE_PERIOD`).
- Product feedback drafts use the sandbox runtime. If the runtime is off or the model times out, the report goes on without a draft.

  **Operators:** Stop all server roles for this upgrade. The migration moves pending report drafts to the sandbox queue.

### Patch Changes

- Screen readers announce completed paragraphs as Hephaestus writes. Ask Hephaestus shows a neutral expression. Its antenna shows when Hephaestus is working, including with reduced motion.
- Deleting an account stops new data exports and removes all of its saved export bundles.
- Conversation maintenance skips accounts during and after erasure. A workspace purge or a verified account claim approves any move or deletion across accounts. The database migration installs the approval key. The server waits for it at startup.
- The agent image no longer installs the `tree` command, which no part of Hephaestus used. Agents list directories with their own file tools and Git, as before.
- Hephaestus uses only observations it can still read when it answers about your work. If it cannot capture the work, it can say that it could not check it.
- The public API contract covers setting and unsetting the practice repository, MCP sign-in discovery, and the public keys that verify provenance records.
- An isolated evaluation server can set its clock, wait for queued work to settle and send identifiers and request digests to a collector. The evaluation controls are off by default.
- Conversation tool results that can copy Slack messages are now erased by the same job as conversation entries, every 15 minutes, so a large backlog usually goes within hours instead of over several weeks. The database clock decides which results are due, and a person whose erasure fails no longer holds back the rest of the workspace. The `rule` label of the conversation retention metrics and alerts tells `entries` from `copies`, and the `privacy_job_completed_total` metric reports the new job as `conversation_copy_retention`.
- Only you can read and change your Hephaestus conversation. Your conversation stays private when an instance admin opens a read-only view of your workspace pages.
- Conversation retention now usually erases a large backlog within hours instead of over several weeks. The job runs every 15 minutes and erases up to 20,000 due entries in each run. The database clock decides which entries are due. If the erasure of one person's entries fails, the other people in the workspace still have theirs erased. The `privacy_job_completed_total` metric reports the job as `conversation_retention`. The new `conversation_retention_deadline_margin_seconds` metric and the `HephaestusConversationRetentionBehind` alert show when the oldest due entry has less than seven days left before its limit. `HephaestusConversationRetentionUnsampled` shows when reads of that metric keep failing or stop.
- The hourly cleanup of expired data exports now clears their data in small batches and retries a busy export on its next run. One busy export no longer keeps the expired data of every other account.
- Hephaestus can show your feedback in a conversation again. Before, its reply stalled until it timed out. Feedback in your conversation is shown and recorded only for you.
- Mentoring telemetry uses declared fields and omits personal content and identifiers. Keep collected mentoring logs and traces for no more than 14 days.
- The bundled PostgreSQL no longer restarts every connection when a health probe times out. Before, a probe that took longer than one second left a process behind. PostgreSQL took it for a crashed backend, so it ended all sessions and recovered again, in a loop. The PostgreSQL image now starts under a small init process that cleans up such processes. Each probe now waits up to 10 seconds.

  Two new alerts watch the database. `HephaestusPostgresDown` fires when PostgreSQL or its exporter does not answer for 5 minutes. `HephaestusPostgresExporterMissing` fires when the chart's exporter has had no scrape target for 5 minutes.

- The list of your reviews on your practice profile opens much faster. It now checks whether the work behind a result is still current only for the reviews on the page you see, not for your whole history.
- The database removes temporary table creation from the Hephaestus roles. Invariant checks now name their table schemas so that a session cannot redirect them to temporary tables.
- Report drafts can retry when the model provider stops responding. While a draft waits to retry, another report can use its sandbox slot. The draft metrics identify when a daily limit prevents a draft.
- Hephaestus now records, for each monitored GitHub repository, whether GitHub showed it public to the workspace's own credential in its last sync. A repository stops counting as public for every workspace once GitHub reports it private, any workspace's sync sees it as not public, or it is deleted. Private, internal and GitLab repositories wait until a later release checks who can see them. Nothing changes yet in what Hephaestus reads. The new metric `monitored_repository_readers` counts monitored repositories by visibility class and proof state. You do not need to change your configuration.
- Monitored repositories, Outline collections and Slack channels now carry a visibility class. A repository starts visible to the whole workspace if it is available and its provider confirmed it public in the last 48 hours. Every other resource starts unproven until a later release checks who can see it. Nothing changes yet in what Hephaestus reads.
- The server stops at startup if its PostgreSQL login can bypass row security. Check that the server uses the application role from the database role setup.
- Before Hephaestus posts feedback on a pull request or merge request, it now checks the current head on GitHub or GitLab, even when it has not yet processed the push event. If the head moved past the reviewed version, the feedback is withheld because the work changed. If GitHub or GitLab cannot answer, nothing is posted and Hephaestus tries again later.
- Hephaestus checks that you are a current, full member of the connected Slack team before it accepts a direct message.
- Feedback that is stopped at the last check before it is published on a pull request or merge request is now shown as withheld, with the reason it was stopped (for example, a new push or a result marked incorrect). Before this fix, it was shown as a delivery failure with no reason. The unpublished draft review or draft notes are also removed from GitHub or GitLab, so they no longer block feedback for later reviews on the same work.
- The server refuses SQL statements when the workspace isolation check cannot analyze them.
- This release applies security updates to practice guidance rendering and the practice script runtime.

## 1.0.0-rc.15

### Minor Changes

- Counts of people now show only from 5 people, to protect individuals.
  **Practices across the workspace** shows a count, a split or a typical range only from 5 developers, up from 3.
  A split with a part of 1 to 4 developers, or with every developer in one part, shows only its total.
  The page now counts everyone whose work was reviewed in the period and who has a standing in a practice.
  Hidden members, members who left, the review scope and the groups the page shows no longer change who it counts.
  **Open feedback** shows only your own figure, without a typical range.
  A suspended account, and a change to a practice's reviewer, criteria or group, can still change the counts.
  The page says that standings rest on earlier reviews only when at least 5 developers have such standings.
  The public activity page no longer counts the contributors it does not name, and its period no longer moves when a person hides.
  Its people helped count now includes every human author of a reviewed pull request, whatever that author or the workspace chose.
  Workspace settings no longer count the people that the public activity page leaves out.
  The Slack channel list no longer counts members who opted out, and the sync view no longer counts each channel's stored messages.
  The instance console counts the members each workspace's member list shows, and withholds a count of 1 to 4.
  In the API, the public-hidden-count operation, the Slack channel's `optedOutMemberCount` and the public page's `unlistedContributors` are removed, and the instance workspace's `memberCount` can be absent.
- A new alert, `HephaestusAgentAttemptsLost`, warns you when more than 1 % of the attempts of one run kind lose their holder in six hours, for example reviews or conversation turns whose sandbox or server stopped mid-attempt. A lost attempt repeats its work, or fails the run when it has no attempt left, so a rising share costs model spend and time. No operator action is needed: a Prometheus that already loads the chart's rule file picks it up, and the runbook has a row for it.
- Generated API clients read the role in a practice definition as a string. Existing role codes stay the same.

### Patch Changes

- The one-host installer has a temporary security exception for CVE-2026-39821 in the k3s local storage provisioner. The exception expires on December 21, 2026. The provisioner still needs a fixed upstream release.
- The maintenance barrier now lasts exactly as long as a database migration: every change set runs on the session that holds it, so it ends with the migration, also when the migration's session is killed. While it is up, servers also reserve no sync job, start no repository lookup for a product feedback filing and start no provider resource registration or removal. The database refuses a new lease on each of these and on runs, outbox actions and provider events, and an action that must run at once answers `503` with `Retry-After` before it waits on any table. A sync request during the migration gets `503`, and a reserved sync that has not started ends as cancelled. The migration logs when the barrier goes up and comes down, each server reports the gauge `maintenance_barrier_raised`, and the critical alert `HephaestusMaintenanceBarrierStuck` fires when it stays up for 30 minutes. Servers of 1.0.0-rc.14 and earlier do not check the barrier, so a stopped upgrade still stops every role ([Work during a migration](https://docs.hephaestus.build/admin/runtime-roles#work-during-a-migration)).
- While a database migration runs, servers claim no queued practice review, conversation turn, outbox action or provider event, and record no new sandbox request. Work that started before the migration finishes. A test email or another action that must run at once answers that Hephaestus is updating. Servers of 1.0.0-rc.14 and earlier do not check this, so a stopped upgrade still stops every role. When the migration ends, also when it fails, the servers take the waiting work again ([Work during a migration](https://docs.hephaestus.build/admin/runtime-roles#work-during-a-migration)).
- The server image no longer contains the Slack Bolt app framework, which Hephaestus did not use. Slack messages, App Home and webhook verification work as before with the same Slack SDK release.
- The server runs on Spring Boot 4.1.3, Spring Security 7.1.3 and Spring Framework 7.0.11. These releases fix the Spring security advisories of 19 November 2026. Install the new release. No other operator step is necessary.

  Two advisories applied to Hephaestus. With CVE-2026-59330, passkey sign-in could accept a cloned security key. With CVE-2026-59333, the address check of the gateway could accept an address of the other IP family as a private address. The gateway still verified the credential of each call. For the other advisories, Hephaestus does not use the affected function, or its configuration stops the attack. For example, the Actuator endpoints that CVE-2026-59414 concerns are available only on the management port.

- The release's software bill of materials lists the GitLab icons that the web app ships, with the upstream release they come from and its MIT license. The web app now ships that license with the icons. The web app looks and works as before.

## 1.0.0-rc.14

### Patch Changes

- An MCP client's "last used" time in workspace settings now changes only when the client signs in, refreshes its access, or makes a tool call that succeeds. A call that the passkey policy, the client's role, or the tool refuses no longer counts as use, so it no longer keeps an unused client's access alive.
- Practice reviews and conversations with Hephaestus run on Pi 1.6.0, up from 1.4.0.
  Reviews and conversations with Hephaestus now find files by name in subfolders: a search for `*.ts` also finds `src/app.ts`.
  A model call whose connection drops, such as a reset or closed connection, is now retried like other short provider failures.
  No configuration changes.
- Hephaestus starts to answer a follow-up question up to two seconds sooner. A conversation's sandbox now waits on the server for its next question, and the server hands the question over as soon as it is queued. Before, the sandbox asked again every two seconds. At most half of `sandbox.gateway.maxConnections` wait at once on each server.

## 1.0.0-rc.13

### Minor Changes

- Every error that the API returns now has one documented shape. The OpenAPI description gives each operation `application/problem+json` error responses with the problem schema. It lists every problem type, so a client that you generate can branch on the type and not on the message text. Each problem always has `status` and `title`. Some errors had an empty body before and now carry a problem too: a request without a valid sign-in, a request that the sign-in check refuses, an ended session refresh, and a request body that is too large. The `WWW-Authenticate` header is unchanged.
- An out-of-memory kill of one process inside a running container, such as a PostgreSQL backend, now raises an alert. Before, `HephaestusContainerOomKilled` fired only when the kill ended the container, so a killed database backend, which makes PostgreSQL end every session, went unreported. `HephaestusContainerOomKilled` now also reads cAdvisor's per-container OOM counter, and the new `HephaestusNodeOomKill` reads the kernel's count of OOM kills on each node from node-exporter. The bundled monitoring stack loads it when `observability.stack.nodeExporters` lists your node-exporters.
- Workspace admins see practice results with no names and no filter by person, unless a workspace owner turns on **Per-person results for admins** in Settings. Each result still shows the work it is about. Workspaces that already ran practice reviews keep per-person results; the change is recorded, and any admin can turn it off.

  **API clients:** while the setting is off, `developer` is `null` on practice-page and conversation feedback in `GET /workspaces/{workspaceSlug}/practices/reviews/feedback`, `GET …/feedback/{feedbackId}`, and the `202` answers of `POST …/feedback/{feedbackId}/recheck` and `…/retry`. A filter by person is refused.

- The bundled PostgreSQL now has memory for every connection that it allows, starts with JIT compilation off, and leaves the node a real margin at the upgrade peak. As a result, a 16 GiB node runs 3 automatic conversation turns at once with `small.yaml`, also with backups on, down from 11 and 7. On the one host it runs 3, or 2 with backups on, down from 10 and 6. With backups, database metrics and the bundled monitoring stack all on, `small.yaml` runs 2 and the one host 1.

  - `postgresql.resources` memory is now `auto`: the chart sizes it from the memory settings and the connection limit, with 26 MiB for each connection. That figure is deliberately cautious until it is measured on a production installation: a database that runs out of memory ends every session. The `small` and `dev` profiles get 4020 MiB, up from 2 GiB and 1 GiB, and `cluster` gets 9251 MiB for its 300 connections, up from 2 GiB.
  - Before the chart derives turns, it keeps 5 % of `sandbox.budget` and the new `sandbox.budget.outsideRelease`, the requests of the workloads outside the release on the same node, free. The `small` profile states the one-host platform's requests there.
  - With sandboxes, a backup never preempts a conversation or the upgrade: when the node is full, it waits for room, and a preemption or an eviction no longer uses up its retry. The scheduled backup Jobs and pgBackRest's server beside PostgreSQL now request 256 MiB, down from 512 MiB, the stanza Job of each upgrade 64 MiB, and the restore keeps 512 MiB in the new `postgresql.backup.restore.resources`.
  - The memory settings of the `small` profile are now chart defaults, so `cluster` and installs without a profile get `shared_buffers` of 256MB, `maintenance_work_mem` of 64MB and `effective_cache_size` of 1GB, which the image derived from the limit before.

  **Operators:** Before the upgrade, check that one node has room for the new PostgreSQL request, and that your values hold no memory limit below it. [PostgreSQL memory](https://docs.hephaestus.build/admin/sizing#postgresql-memory) gives the size.

- An admin's MCP client can now try a practice before anyone relies on it. `save_practice_draft` saves a practice folder as a draft practice, or as a version beside a practice in use. `try_practice` runs it on one pull request, merge request or issue and waits up to 50 seconds. `get_practice_trial` reads a trial later, and `remove_practice_draft` deletes a draft. A trial always gives its status and outcome. It gives its problems and cited lines only if every person whose work it read chose **Cloud**. The trial tools need permission to change practices, and the consent page now says so.
- Practice setup now shows which practices are edited in the practice repository. Such a practice is read-only there: you cannot edit, delete, or reset it, move it to another group, or accept a catalog update for it. You can still change its feedback mode and its position in its group. Its panel names the repository and, when its current version was read from there, the commit. **Edit in Hephaestus** makes it editable in Hephaestus again after you confirm. The history of a practice in Practice reviews shows the commit that each version from the repository was read at.
- You can now keep practices in a practice repository without the API. **Practice setup** shows the **Practice repository**: set it to one of your monitored repositories, with an optional directory, change it, or unset it. A practice edited in Hephaestus offers **Move to repository**. After you confirm, Hephaestus reads the practice's folder from the default branch, and the practice becomes read-only in Hephaestus. When Hephaestus refuses the move, the dialog shows the reason, and for a folder that is not valid, lists each problem with its file and, where known, its line and column. Each of these changes asks for a recent sign-in.
- A workspace admin can sync practices from the practice repository's default branch with `POST /api/workspaces/{slug}/practice-repository/sync` or the MCP tool `sync_practice_repository`. A new folder becomes a practice with feedback mode Off, a changed folder adds a version, and a draft practice with the folder's name goes into use with feedback mode Off. A practice edited in Hephaestus does not change, and an invalid folder changes nothing. A practice edited in the repository whose folder is gone is reviewed by nobody and keeps its history. Syncing the same commit again changes nothing. The sync report gives the status of each folder, each problem with its file and line, and whether a trial ran each new version, and `get_practice_repository` returns the last one.
- A workspace can keep its practices in one monitored repository, its practice repository. An admin sets it with `PUT /api/workspaces/{slug}/practice-repository`, commits a practice's folder on the default branch, and moves the practice there. Hephaestus reads the folder first and refuses the move when it is missing or not valid. A practice edited in the repository is read-only in Hephaestus, except for its feedback mode and position, and `get_practice` says where it is edited. Moving it back to Hephaestus keeps its current version, and unsetting the practice repository moves every practice back. Nothing is deleted.
- Practices across the workspace no longer shows a count of 1 or 2 developers. A bar with such a part, or with everyone in one part, shows only its total. A typical range needs 3 other developers and is not shown when its two ends meet. Your Practice profile now says whether admins in your workspace see your results with your name.

  **API clients:** a hidden count is `null`. In `GET /workspaces/{workspaceSlug}/practices/workspace-overview`, a split's `developers`, `noneYet` and each part's `developers` can be `null`. In `GET …/practices/tiles`, `developersWithAStandingInWindow` can be `null`, and a tile has no `middle` when its typical range is withheld.

- Hephaestus now resolves the thread of its own line note or file note on a pull request or merge request when a later review shows that every problem the note named is fixed. The review must read the new version in full, and the code that the note quoted must be gone. If a problem comes back, Hephaestus reopens the thread on GitHub. On GitLab it only resolves threads, because GitLab does not say who reopened one, so a problem that comes back gets a new note. A thread that a person resolves, reopens or replies in is left to people for good. A new alert, `HephaestusFeedbackThreadChangeFailing`, fires when GitHub or GitLab does not confirm such a change.
- A review on a pull request or merge request now finds the points that an earlier note on the work already raised, unless Hephaestus closed that note as fixed. Before it posts, the review sees that earlier note and its link. It can then leave out the repeat, or keep it only when it adds something that the earlier note does not say.
- `HephaestusBackupStale` now fires on every installation with backups, also with only the bundled monitoring stack, and also when a backup never runs. The server reads when a backup last succeeded from the two backup CronJobs and reports the age as `database_backup_age_seconds`. A backup Job that waits `Pending` on a full node fails no Job, but its age grows, so the alert fires after 30 hours. When the server cannot read the CronJobs, or one is missing, the alert fires after 15 minutes. The rule no longer needs kube-state-metrics.

  The alert moves to its own rule group, `hephaestus-backups`. The chart renders that group only with backups on, in the bundled stack and in the alert rule ConfigMap and PrometheusRule, because only then does the server report a backup age. The ConfigMap now holds the groups that apply to the release, not the rule file unchanged.

  With backups on, the server gets one new permission: `get` on exactly those two CronJobs, in the release namespace. Without backups or sandboxes, the server still has no Kubernetes API token.

  **Operators:** With `postgresql.backup.enabled` and without `sandbox.enabled`, state `networkPolicy.kubernetesApi`. The chart refuses to render without it.

- The server serves the web app itself, so a release runs one image fewer: the `webapp` image and its Deployment are gone. Every page and file carries the server's one header policy, and the web app reads its settings from the page, without a separate configuration script. Assets are precompressed and cached for a year, and a workspace host still serves only the web app.

  **Operators:** Before you upgrade, move `webapp.securityContact` to `server.securityContact` and `webapp.legalOverrides` to `server.legalOverrides` in your own values, and remove `webapp.replicas`, `webapp.resources` and `images.webapp`. The chart refuses the old keys. Your Gateway sends every path to the server; it needs no route change from you.

### Patch Changes

- Recording activity no longer updates an index that no query reads. The upgrade removes the index without blocking writes.
- A practice review no longer says that a newer review replaced a practice when none did. A practice whose sources changed before it started is now marked as such, and a practice that the review did not get to before it ended is marked as not yet measured. Hephaestus measures both again: it schedules one follow-up review of the same version of the work, instead of waiting for the work to change.
- A disconnected integration no longer shows "Check … for what Hephaestus left", and no alert email says that Hephaestus could not confirm a removal. Since rc.8, **Provider removals** records each removal that a provider did not confirm, and an instance admin releases it there. A warning that rc.3 to rc.5 left on a connection stayed until the connection was reconnected. The upgrade clears it.

  **Operators:** If this instance ever ran 1.0.0-rc.3, rc.4 or rc.5, list the connections that still carry the warning before you upgrade, and remove what they left at the provider. See the migration guide.

- The review on a pull request or merge request is no longer at risk of stopping before it is published. The instructions for writing feedback no longer contradict each other about when a review is final or whether it may praise the work.
- Connection audit records no longer keep the admin who connected, changed or disconnected an integration, or the reason they gave, for more than 365 days, like configuration audit events. A server job removes them every day at 00:25. The event and its time stay until the workspace is removed, so a repeated provider event still changes nothing. Before, the whole record stayed that long.
- Some columns store a fixed set of values, such as a status, a kind or a role. The database now refuses a value in them that the server cannot read. The upgrade checks the rows that are already stored.

  Earlier upgrades corrected each such value that a release stored. Thus, the upgrade usually needs no action. If a row was changed by hand, the upgrade stops before it checks that table. It names each column with its number of such rows.

  **Operators:** Only if the upgrade stops at a table's stored rows: correct them as the migration guide describes. Then start the upgrade again.

- The first emails that the server sends after it starts no longer hold up its other background work while the mail library loads.
- A GitHub repository with more changed pull requests or issues than one sync run reads, for example after a long outage, now catches up over the next runs. Before, every run read the same newest changes again, stopped at its limit, and never reached the rest.
- When someone uninstalls the GitHub App, Hephaestus now removes the workspace's Outline webhook subscription and Slack bot token before it erases the workspace. Before, these removals waited for an instance admin under **Provider removals**, and Outline kept sending document events that Hephaestus refused.
- Workspace admins can now disconnect GitLab from **Administration → Integrations → GitLab** with **Disconnect GitLab…**. Before, a GitLab connection could be disconnected only through the API. Like the Slack and Outline dialogs, it says what the disconnect erases and what stays in GitLab. Afterwards, **Reconnect GitLab** connects the workspace again with a new token.
- The GitLab sync that runs after you connect, and when the server starts, now runs the same steps as the scheduled sync. It checks that each project is still available and records an error on a project whose sync did not finish, as the scheduled sync already did.
  A server start or a rolling deploy no longer syncs a GitLab connection again when its last successful sync finished less than `SYNC_COOLDOWN_MINUTES` minutes ago. A new connection always syncs.
  The sync after you connect, and at server start, links commits to every merge request again, so a commit that arrived after its merge request was last read gets its link. When linking commits to merge requests fails, the next sync reads those merge requests again instead of skipping them.
- A GitLab project with more changed issues or merge requests than one sync run reads, for example on the first sync of a large project, now catches up over the next runs. Before, such a first sync marked the project as synced up to that moment, and later syncs never read the issues and merge requests it had not reached. A later sync with that many changes read the same newest pages on every run.

  After the upgrade, the first sync of each GitLab project reads again the changes since its last complete sync, once.

- A GitLab sync that you stop after its last step now finishes as succeeded instead of cancelled, because nothing was left to stop. A GitLab sync that fails now shows its real cause instead of a generic message. A GitLab sync that ends with warnings now says which step did not complete and for which project or group.
- When someone resolves a thread that Hephaestus started on a pull or merge request, a later review no longer treats a new note on the same problem as a repeat of that thread.
- Each JSON column now accepts only the JSON type that the server writes there. A value of another type, such as a JSON string where the server stores an object, is now refused when it is written. Before, it failed only when the server read it.

  The upgrade checks the rows that are already stored. The server has always written these types. Thus, the upgrade usually needs no action. If a row was changed by hand, the upgrade stops before it checks that table's stored rows. It names each column with its number of such rows.

  **Operators:** Only if the upgrade stops at a table's stored JSON values: correct them as the migration guide describes. Then start the upgrade again.

- A pull request, issue or review stored without its repository no longer makes a review or an evidence check fail with an error. Hephaestus now treats it as work it cannot see, so it neither reads it nor sends feedback about it.
- The one-host k3s platform now runs Traefik v3.7.19, which fixes known vulnerabilities in its Go runtime and its Go cryptography library. The installer of this release restarts Traefik once.
- The bundled PostgreSQL metrics exporter runs the v0.21.1 release, which fixes CVE-2026-97054 in its Go runtime. Before, the release shipped an unreleased build of the exporter. No operator action is needed.
- On **Practice reviews**, the link from a practice's observations and the link from a failed practice script now say **Open in Practice setup** for a practice edited in the practice repository, and open its read-only view instead of an editor it does not have. If another admin moves a practice to the practice repository while you edit it, your changes stay on screen to copy, the editor says why, and saving turns off. **Edit in Hephaestus** there lets you save them again.
- Disagreeing with feedback on your Practice profile or in a conversation, or marking it **Does not fit my work**, no longer stops Hephaestus from raising the same point on the work itself, such as your pull request, merge request or issue. Your answer there stays private and holds back only your private feedback. Disagreeing with feedback that Hephaestus posted on the work still holds back the same point there.
- A push or an edit no longer leaves an earlier automatic review that has not started to run on the old version of the work. The push or edit now waits until that review would start, then replaces it, so a review that has not started does not run on work that has already changed.
- A practice in feedback mode Off that also reviews when the work is opened, marked ready, merged, closed, published or archived no longer reviews every push to a pull request or merge request, or every edit of an issue or document. It records its observations at those moments only. Reviews of a push are now shorter, so a quick follow-up push is much less likely to throw away the feedback of the practices that you approve or that send automatically. A practice that you switch from Off to Approve first or Automatic is reviewed on the next push that changes what it reads.
- After a review posts its notes on a pull request or merge request, it checks them again against notes that other reviews posted on the work after this review was ready to post. When a new note raises a problem that such a note already raised, the review can rewrite its note to point to the other one.
- A practice that a newer review took over no longer goes unmeasured when that review ends without measuring it or a person cancels it. Hephaestus now measures it again at the same version of the work, once every review of that version has ended. A cancelled review also no longer erases a practice that an earlier review still owed.
- A retried review whose first try was interrupted while it handed its results on now still delivers their feedback. Before, the retry could finish the review without composing feedback on results it had already accepted.
- When a review's time runs out while a practice is still in progress, Hephaestus now keeps the practices that it finished and tries the unfinished practice again. Before, a practice that did not stop in time could end the whole attempt without any of its results.
- Silent Mode now also stops a GitLab feedback write that was already on its way when Silent Mode was turned on. Before, such a write could still reach GitLab. Nothing changes while Silent Mode is off.
- The web app's page now runs only the scripts that carry the nonce of that page load, under a strict content security policy. If a proxy or CDN sits in front of Hephaestus, make sure it does not cache the web app's page or add scripts to it: a script that it adds no longer runs.
- Commands that Hephaestus runs for its tools in a review or a conversation no longer inherit the runtime's credentials: they see only the shell's basic settings and Git's settings. Its file tools open only the sandbox's workspace, and text that a sandbox sends to be stored or published has credential-shaped strings replaced.

## 1.0.0-rc.12

### Minor Changes

- Workspace admins can change who reviews many practices at once. On **Review settings**, under **Feedback mode**, select practices, then choose **Change selected practices → Reviewed by** and pick Hephaestus, People or Nobody. People asks once for the reason, which every selected practice records. Each practice keeps its read sources, practice script and scan settings, so choosing Hephaestus again later restores how it was reviewed. Each change saves a new version, so an earlier reason stays in the version history. A practice that Hephaestus cannot review, or that changed meanwhile, stays as it was, and the summary names it.
- Get started now waits in the bottom-right corner of your workspace pages, with a count of the steps you have done. Select it to see what is left before your first practice review. On your first visit the list opens once by itself, without blocking the page or taking your place, and the guided tour no longer opens over the Practice profile. A learn step opens its tour chapter from any page, and the list comes back when the chapter ends. Hide the list at any time; **Get started** in the account menu shows it again. The **Ask Hephaestus** button moved to the header, where its dot still shows a new answer.
- A workspace admin can now connect an MCP client, such as Claude Code, to a workspace that requires an admin passkey. The consent page asks the admin to confirm with their passkey before it allows the client. Every MCP client, in any workspace, now keeps its access until an admin disconnects it or it goes unused for 90 days, instead of ending with the web session that approved it; a refresh token that is used twice ends its access at once. Workspace settings show when each client was last used and until when an unused client keeps its access. An account whose passkey recovery is pending, and an instance admin on an instance that requires a passkey from its instance admins, still cannot approve a client, and the consent page names the reason. A client approved before the workspace turned on its passkey policy stays refused until an admin approves it again with a passkey.
- Workspace admins can save a practice folder to try before anyone relies on it. A slug that the workspace lacks becomes a draft practice, which no review uses and members never see. For a practice in use, the folder becomes a version beside the current one; a trial can run it while reviews keep using the current version, and the version history leaves it out. A trial can now name the version it tries. **Activate** puts a draft practice in use in feedback mode Off, and deleting a draft also deletes its trials. The API is `/api/workspaces/{slug}/practice-drafts`.
- Workspace admins can try a practice on one GitHub or GitLab pull request, merge request or issue before they rely on it. A trial reviews the work as a requested review does and spends from the same AI budget, but it records no observation, sends no feedback and counts in no standing, overview or review metric. The developer whose work it read does not see it, and their own reviews of that work run as usual. Start a trial with `POST /api/workspaces/{slug}/practice-trials` and read what it found with `GET /api/workspaces/{slug}/practice-trials/{id}`. Only one trial of a workspace runs at a time (`hephaestus.practices.trials.max-active`). What a trial found is deleted 30 days after it ends (`hephaestus.practices.trials.retention`), and at once when a person whose work it read is erased. Operators get the metric `practice_trial_ended_total`.
- **Your reports** now shows who can read each report (Private, Can become public, or Public) and a status line with when you sent it, the issue it became, and how that issue was closed. Allow public is now a small switch on the report, and the page explains it once, with a link to your default in your settings. Instance admins see the same on **Product feedback**: whether the reporter allows a public issue, when a held report becomes public, and the model's draft while it waits. The admin card also puts the sender and workspace on their own line, and the browser details wrap.
- A review whose captured evidence is larger than its sandbox holds now closes as Partial and says “The work’s evidence was larger than a review can hold.” Before, it said that something the review needs was not ready. The reason describes the size of the evidence and makes no claim about the work.

  **Operators:** Stop every role before this upgrade, as **Stop every role before recording reviews whose evidence was too large** describes. The previous server cannot read the new stop reason. `HephaestusReviewsIncomplete` leaves out `evidence_too_large`, as it leaves out `readiness_refused`. Make your own alerts on `practice_review_ended_total` do the same.

- Feedback that Hephaestus can no longer send now says why. When Hephaestus loses access to the work, the reason is **Hephaestus can no longer see the work.** When consent to read the work ended, for example in a Slack channel, the reason says that consent ended. Before, an edit or a retraction of feedback reported both as **The work no longer exists.**, and a first post reported them as **The practices behind this feedback no longer require approval.** That reason is gone; feedback that carried it now shows that Hephaestus can no longer see the work. The feedback check before a send also says which of these happened, where before it said that the work was in a state that takes no feedback. A document deleted in Outline now counts as removed work, as deleted GitHub and GitLab work already did. Work that Hephaestus no longer stores, such as a document in a collection you removed from Hephaestus, reads as work that Hephaestus can no longer see.

  **API clients:** The `stopReason` filter of the practice review feedback lists (`/practices/reviews/feedback`, `/feedback/locations`, `/feedback/reasons`) no longer accepts `APPROVAL_NO_LONGER_ELIGIBLE`. Filter by `ITEM_NOT_VISIBLE` or `CONSENT_WITHHELD` instead.

  **Operators:** Install this change in the stopped window before the 1.0.0 cut. Stop every runtime role before the migration, then start only the upgraded roles. Use the stopped upgrade procedure. Do not run old and new servers together during this change.

- The new `HephaestusMetaspaceNearLimit` alert warns when a server's Metaspace stays above 80 % of its maximum for 10 minutes, so you can act before a slow growth stops the server with `OutOfMemoryError: Metaspace`. The heap and container memory alerts do not see Metaspace. A server that runs out of Metaspace soon after each start fires `HephaestusServerRestarting` instead, and its runbook row now points to this alert. No operator action is needed: a Prometheus that already loads the chart's rule file picks it up.
- Erasure recovery after a database restore now also erases the old words of Slack messages that their authors edited or deleted in Slack after the recovery point. Before, a restore brought those words back. A deleted message is deleted again. An edited message has no words until the next history read of its channel stores the words that Slack shows then.

  **Operators:** A recovery manifest now uses version 4 and lists `slackMessageChanges` beside the other erasures; a manifest of version 3 or earlier stops startup. After each Slack edit or deletion, the server logs a `slack.message_changed` event with the IDs to list. See [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery).

- The server image is now `ghcr.io/hephaestus-build/server`, and the review sandbox image is now `ghcr.io/hephaestus-build/agent`. The chart values `images.application-server` and `images.agent-pi` are now `images.server` and `images.agent`. Earlier releases keep their published images under the old names, so a rollback to them still works. The old packages get no new tags: `application-server:latest` and `agent-pi:latest` stay on 0.95.1, the last stable release under the old names.

  **Operators:** Before you upgrade, rename `images.application-server` and `images.agent-pi` in your own values. Also update every registry mirror, pull-through cache or allowlist that names `application-server` or `agent-pi`. A server outside the chart reads its own image from `HEPHAESTUS_IMAGE_SERVER`, not `HEPHAESTUS_IMAGE_APPLICATION_SERVER`.

### Patch Changes

- The setting `hephaestus.agent.image.pull-policy` (`HEPHAESTUS_AGENT_IMAGE_PULL_POLICY`) is removed. It never changed how the server pulled the agent image. A value that you still set is ignored.
- The project now rescans, every day, the exact images that its staging and production hosts run, read from the signed deploy channels. Before, the daily rescans read the newest `main` build and the latest stable release, so a frozen staging build or a release candidate in production went unscanned. A CVE that CISA lists as exploited, a critical finding or a finding the vulnerability policy refuses now opens a tracking issue at the next run, whether or not a fix exists. No operator action is needed.
- The server no longer records which branches and tags each monitored repository had at its last fetch. Nothing reads that record since a pull request's freshness depends only on its own commits. New GitLab webhooks no longer subscribe to tag push events, which nothing reads. A webhook registered earlier still delivers them, and the server acknowledges and drops them.

  **Operators:** Stop every runtime role before this upgrade's migration, which drops two columns that the previous release still writes. See the migration guide.

- The server now states its request limits instead of relying on defaults: a request header block of at most 8 KB, a form body of at most 2 MB, and at most 2 MB of an unread body. Tomcat refuses a larger request before any application code runs. The sandbox gateway applies the same header limit, which it did not receive from the server's settings before. The values are the ones the server already used, so no operator action is needed.
- A review that waits because its workspace's model budget is spent no longer keeps a review sandbox for hours. Hephaestus frees the sandbox within a minute, so other workspaces' reviews can use it. When the budget allows reviews again, the review gets a new sandbox and runs as it would have before. The `agent_sandbox_reaped_total` metric counts these with `reason="held"`.
- Text from pull requests, merge requests, issues, comments, Slack threads and Outline documents now reaches the review and Hephaestus with each character that does not show written as `⟦U+XXXX⟧`. A quote in feedback can show such a marker where the original had an invisible character. Code, diffs and repository files keep their exact bytes. Once, after the upgrade, a result whose work holds such a character reads as changed work, because its source fingerprint follows the new rule: a review of that work that runs during the upgrade ends as replaced, and the next review of the work reviews it again.
- Release vulnerability scans now report the Java runtime flaws that a vendor fixes in an out-of-band build. Before, a scan matched no flaw against a runtime such as 25.0.5.0.3, though the fix is 25.0.5.1, so the daily rescan reported the server images that ran it as clean. No operator action is needed.
- Adding an AI provider connection, as an instance or a workspace admin, no longer holds a database connection while Hephaestus looks up the provider's host. Sign-in no longer looks up a client address that is not an IP address.
- When a practice page card is not prepared because an earlier card already covers the same observation, the review now records that the card would add nothing new. Before, it recorded that the feedback had no evidence.
- The Hephaestus name now appears in one color everywhere: in the app, on the sign-in pages, in the Chrome extension, in the documentation, and on link previews. The app's accent blue now matches the Hephaestus mark, so links, selections and new feedback use the same blue as the logo, with slightly more contrast in light mode.
- A slow outbox action no longer delays the others on the same server. Before, a server started new outbox actions, such as emails, Slack posts and notices, feedback deliveries and their corrections, and GitHub issue filings, only after every action it had started earlier had finished, or after two minutes. Now each server starts a due action as soon as one of its slots is free. The log event `action.batch.outlived` is replaced by `action.attempt.outlived`, which names the action that ran past its lease.
- An outbox action whose server stopped mid-attempt is no longer retried after its deadline. Before, another server took it again however late, so a product feedback draft could still call the model after its deadline. Now an expired action that wrote nothing ends as expired. An action that may already have written is still checked against the provider first, as before.
- Teams, Practices across the workspace and Members start loading when you point at their link, so they usually open with their content instead of a loading placeholder.
- When the model is busy, practice reviews now wait their turn instead of starting together and all running out of time. A model takes another review only when it shows it can serve it, and a waiting review shows as queued, uses no review sandbox, and keeps its whole time and its whole outage allowance for when it starts. Operators can follow it with `agent_review_pool_held` and `agent_review_pool_admission_wait_seconds`.
- A restarted or upgraded server takes requests sooner after it starts. The chart now checks a starting server every 2 seconds instead of every 10, and its readiness every 5 seconds instead of every 10. A server still has 12 minutes to start, so a server that waits for its database migration is not restarted earlier. No operator action is needed.
- Product feedback drafts no longer wait behind every practice review. Before, a draft got model capacity only when no other call waited, so a busy instance could leave a report in **Drafting** for many minutes. Now a draft waits its turn in the model's call pool and moves up while it waits, like other background calls, so practice reviews that keep arriving cannot hold it back.
- The Practice profile and Practices across the workspace load faster. They no longer check the work behind every result of the last 90 days. They check only the results that a standing quotes.
- Version 1.0.0-rc.11 has no release: its release would have shipped six changes without their notes. This release carries the changes and notes of 1.0.0-rc.11, including the notes on CVE-2026-114938, whose fix this release ships.
- A retried review whose earlier results can no longer be verified or used no longer starts a feedback composition with nothing to compose. It ends without spending a model call on it. Reviews that stopped before the upgrade still settle as before.
- When a review that you asked for with a comment ends without new feedback, Hephaestus now posts its answer without holding a database connection while it waits for GitHub or GitLab. A slow provider no longer takes connections from other work.
- When work resolves a piece of feedback but names no pull request or merge request, your Practice profile and weekly digest now read "resolved by the work." without a stray space before the period.
- A practice review on a busy model no longer spreads its time so thinly that it runs out with almost no practice finished. It now finishes its practices oldest first, and practices whose feedback reaches someone start before those in feedback mode Off. What does not fit in the review's time is measured in a later review of that work.
- Release vulnerability scans now cover the server's Java runtime. Before, the scans saw the server's libraries and operating-system packages but not the JRE that runs them, so a Java vulnerability appeared in no report. Each build, release and daily rescan now matches the JRE against known vulnerabilities and judges the findings under the same policy. A release whose server image has no JRE, or a JRE other than the pinned one, is refused. No operator action is needed.
- The server uses compact object headers, so the same work needs less Java heap.
- The server runs the fixed Java runtime 25.0.5.1. It fixes the remote code execution flaw CVE-2026-114938 and the nine other flaws of the OpenJDK advisory of 17 November 2026, CVE-2026-114939 to CVE-2026-114947. Because the runtime is fixed, the server runs the AVX-512 Base64 decoder again. No operator action is needed.
- The server leaves the virtual-thread scheduler at the JVM's default ceiling. On Java 25, requests that wait for the network no longer need the larger ceiling.
- Hephaestus has a new tagline, _Put good practice to work._, and a clearer description of what it does: it helps your team put good engineering practices into everyday work, with feedback on the work, in a weekly digest, and on your Practice profile. You see it on the sign-in page, in link previews, in the Slack app home, and in the documentation.
- When a practice review cannot verify that the sources of a practice still hold, it now records why: the practice's withheld detail and the server's `Practice start` log line name the reason, such as an expired occasion record, instead of only that the sources could not be verified.
- The web app image runs nginx 1.30.7, which fixes CVE-2026-113425, CVE-2026-118899, CVE-2026-121810, CVE-2026-123007, CVE-2026-123633 and CVE-2026-123634 in nginx 1.30.6. No operator action is needed.
- Fewer practice results are withheld when a review searched the repository but described the search in other words. A review now names the word it searched for in what it looked for. When it does not, it is told which searches it ran and which field to fix. Results that claim an absence without a matching search stay withheld.
- Work that only bots wrote or reviewed no longer shows up as a partial review that "was not ready". Hephaestus starts no review for it, and the event says "Hephaestus does not review work by bots." Work by a person outside the workspace's review scope is handled the same way, with that reason. If someone asks for a review of such work, the answer gives the reason at once. Backfills and scheduled reviews count this work as skipped.
- The feedback form opens as a panel in the bottom-right corner and no longer blurs or blocks the page, so you can look at and use the page you are reporting on. Minimize it or press Escape to set your draft aside in the corner, and pick it up again later.
- When the files a page needs fail to load, for example because your network changed, the page now reloads once. If that does not help, it says that the page could not load and offers a reload, instead of staying blank.
- Automatic pull request reviews no longer withhold their practices when someone pushes to another branch, adds a tag, or when a bot comments on the pull request. A practice now counts as outdated only when a source it reads changes: the pull request's commits, its record, or a source the practice declares, such as the discussion. Results recorded before this release keep their fingerprints: a push to another branch or a new tag no longer ends them, and they still count as outdated when any source they recorded changes, as before.

  **Operators:** This upgrade must be stopped: scale the server to zero, migrate, then start it. See [Stop every role before practices stay current on their own sources](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).

- A product feedback report in **Drafting** now says when the AI model started to draft it and about when it goes on without a draft. If the model is busy with other work, the report says that the draft waits for it. If no draft is ready by that time, the report goes on as you wrote it and stays private. Before, **Drafting** showed no time, so a slow draft looked stuck. A drafted public report now shows **Public soon** and the time it becomes a public issue, unless you keep it private or edit it. Admins see the same drafting times in the product feedback console.
- Work that release candidate 8 or an earlier one withheld as not ready is reviewed again the next time it changes. The upgrade rewrites the stored reason automatically.
- Erasure recovery after a database restore now also erases again each Slack channel that an admin revoked or that Slack deleted after the recovery point. Before, a restore brought back its messages and threads. A version 4 recovery manifest also lists these channels as `slackChannelErasures`, and the server logs a `slack.channel_erased` event with the IDs to list. See [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery).
- When a review's attempts keep failing because the review sandbox stops on an unexpected error, the job now says whether it stopped while it prepared the workspace or while it ran the review, and the kind of error, instead of only that the attempts ran out.
- The model usage of a practice review now records which practice made each call. A review that runs out of time also keeps a record of what each unfinished practice was waiting for, even when its sandbox is stopped. Both make a slow or stopped review easier to diagnose.
- A practice that you set to **Reviewed by Nobody** or **People** now keeps its read sources, practice script, scan settings and review limits, unused. Choose **Hephaestus** again and the practice reviews as it did before. Until now, saving with another reviewer removed them, and switching back did not bring them back.
- The server loads its startup cache again when the chart's flight recording runs. It becomes ready about 4 seconds sooner, and it uses about 140 MiB less memory for class metadata.
- The server turns off the Java runtime's AVX-512 Base64 decoder, which the reported remote code execution flaw CVE-2026-114938 affects. It stays off until the image ships a fixed Java 25 build.
- The server reserves more memory for class metadata on Java 25, so a long run under review load stays well below the limit. At the default 3 GiB memory limit, the Java heap is about 34 MiB smaller.
- In a conversation, Hephaestus no longer tells a developer whose account has no linked Slack identity in the workspace's Slack that they took part in no Slack conversations. Their Slack conversations now read as unknown, with the reason, instead of as none.
- Exported traces carry technical data only. A span names a request or a provider call by its route template, never by an address that can name a person, and names an error by its type, without its message.

## 1.0.0-rc.10

### Minor Changes

- API clients: `GET /api/user/features` no longer returns `ADMIN`. To tell whether the signed-in account is an instance administrator, read `appRole` (`APP_ADMIN`) from `GET /api/user`, as the web app does. The response keeps `PAGE_EXPERIENCE_METRICS`.
- A production server no longer publishes its OpenAPI description or Swagger UI. It refuses to start when the description is turned on, and configuration readiness names the setting.

  **Operators:** If you set `SPRINGDOC_API_DOCS_ENABLED` to anything other than `false` on a production server, remove it before you upgrade. It is off by default.

- Checking a GitLab token and listing its groups and projects while creating a workspace now share a rate limit per account: 30 calls per 10 minutes by default. Two optional settings change it: `HEPHAESTUS_RATE_LIMIT_GITLAB_PREFLIGHT_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_GITLAB_PREFLIGHT_PERIOD`. When a token check fails, the workspace wizard now shows the server's reason, for example how long to wait.
- Integration connections in progress are now signed with their own secret, `HEPHAESTUS_INTEGRATION_OAUTH_STATE_SECRET`, instead of a key derived from the webhook secret. Configuration readiness reports a missing or reused value. The server no longer reads `AGENT_MAX_RETRIES` or `HEPHAESTUS_MENTOR_CONVERSATION_RETENTION`. The Slack setup guide now names the **Activating** and **Activation failed** states of a channel.

  **Operators:** Before the upgrade, run `hephaestus-keys.sh` from the target release to add `HEPHAESTUS_INTEGRATION_OAUTH_STATE_SECRET` to the release Secret. Replace `AGENT_MAX_RETRIES` with `HEPHAESTUS_AGENT_CAPACITY_REVIEW_RETRIES` and `HEPHAESTUS_MENTOR_CONVERSATION_RETENTION` with `HEPHAESTUS_FEEDBACK_RETENTION` if you set them.

- Workspace admins can download a practice as a folder of files: **More actions → Download as files** on a practice's row in **Practices**. The folder holds `practice.md` (YAML front matter, then the criteria), and the guide, visual and practice script when the practice has them. An MCP client can export a practice with `export_practice` and check a folder with `check_practice_files`, which reports each problem with its file, line and column, saves nothing and calls no model. [Practice files](https://docs.hephaestus.build/user/practice-files) describes the format.
- The OpenAPI description now marks each enum that a public operation returns as open: a string with its known values as examples. A client that you generate from it, in any language, keeps working when a newer server sends a value that the client does not know. Observation outcomes and problem severities stay closed. Responses are unchanged.
- A connected MCP client, such as Claude Code, can now also change a workspace's practice configuration when its admin allows it: add practices from the catalog, create, change, reset and remove practices, set feedback modes and practice groups, choose the repositories and people that Hephaestus reviews, and pause or resume feedback. The consent page shows the extra scope, a client that the admin allowed only to read asks again before its first change, and each change is recorded under the admin's account, and its audit record keeps which client made it. A tool that cannot do what it was asked now gives the same reason as the web app, for example a changed version or an unknown practice. Operators get the alert `HephaestusMcpToolsFailing` and the metrics `mcp_tool_calls_total` and `mcp_auth_refusals_total`.

### Patch Changes

- Feedback no longer claims that something is absent from a whole repository when the review searched only part of it. A result that says a whole category is missing, as in "no persistence vocabulary", "nothing auth-related" or "no cache of any kind", is now withheld, because a search for a few words cannot show that. A result that lists several missing things, as in "no entity, controller, or cache classes", needs a search for each of them. Before, such a sentence could reach a developer while the repository did contain an entity, a repository class or an endpoint.
- Filtering the configuration audit log by a type now also shows entries recorded under that type's earlier name, such as model assignment entries written as "agent binding".
- Configuration readiness and database migration messages link to the docs of the release that runs. A release links to the release docs, and any other build to the docs of the next release, as the web app already does. Problem types in API errors stay the same in every build, because a client identifies an error by them.
- Docs addresses from earlier releases work again. The nine admin pages that the new docs site dropped, and the old redirect addresses, now go to the page that owns their content today. Links in the upgrade guide and the changelog go to the right heading, including the alert response section that the alert rules link to.
- A GitLab group webhook that a 1.0 release candidate registered now records which Hephaestus connection owns it, the first time the server checks it after the upgrade. Disconnecting such a workspace then removes its webhook from GitLab, as it does for a webhook registered by 1.0. Nothing to do for operators.
- A GitLab permission error on one project no longer marks a valid workspace token as refused, so it no longer pauses the workspace's sync.
- While silent mode is on, Hephaestus no longer rotates GitLab tokens, and the workspace shows the token as expiring instead. A restore clone that holds copies of the live tokens thus cannot revoke the tokens of the live installation. The connection audit now records each GitLab token rotation, and a failed token check logs the HTTP status of GitLab's answer.
- Model assignments now use their product name everywhere. The error for a model assignment that does not name exactly one model says "model assignment" instead of "binding", and the API reference calls model purposes and model assignments by their names.
- Observations that a review records while a practice's feedback mode is **Off** no longer count toward anyone's standing, on the Practice profile, in Practices across the workspace or in conversations. Workspace admins still see them in Practice reviews. Turning feedback on later does not make them count, so you can watch a new practice with feedback Off before it affects anyone's standing. Observations recorded before this release keep counting as before.
- Reviews no longer slow down for about an hour after a server crashes or is killed while reviews run. The model capacity that the stopped server held now comes back over three minutes, not all at once, and a low model call limit is no longer cut on a few slow calls. A normal rollout did not have this problem, because it lets running calls finish first.
- A review result that cites nothing and rests only on the sources it checked, such as a practice that does not apply to the changed paths, now shows its text on a developer's practice pages and in practice reviews. Before, its text was hidden and the review said that source access could not be verified. Its text is now hidden only when a source that it rests on is refused, and it is still never sent as new feedback.

  A developer's practice pages and practice standings also load their review history faster: the history read no longer loads each result's evidence. Each result records the sources that it rests on when it is written, and the upgrade records them for earlier results, one page at a time.

- Resetting a practice to the catalog, or accepting or declining its catalog update, no longer undoes a move to another group that someone made after the comparison was shown. The action is refused instead, so the comparison is read again with the practice where it is now.
- A practice visual now accepts only the `pv-*` theme classes in its `class` attribute, so a picture cannot pick up the styles of the page around it. The editor names the class to remove.
- The header now names a deployment by its `deploymentEnvironment` when it is not production, staging or local, for example "Dev" or "Preview", instead of calling it "Local". A preview deployment no longer links its pill to a pull request.
- A review attempt that fails without a result now says why on its job, without the review sandbox's log: for example that no practice produced a result, that the attempt's time ran out before the review started, or which kind of error stopped the review sandbox. When Hephaestus answers a review's results with its own error, the job names the step that failed and the kind of cause. When no practice was evaluated and no model was called, the job says that too.
- The server image now runs Java 25, the current long-term support release of Java. At startup, the server log shows one warning about native access, which is expected. Building the server from source now needs JDK 25.
- Heph no longer tells a developer whose account is not linked to the workspace's GitHub or GitLab instance that they merged, reviewed or opened nothing. Their activity, open pull requests or merge requests, assigned issues and review requests now read as unknown, with the reason, instead of as zero.
- The old admin address for View as user, `/admin/workspaces/<workspace>/users`, no longer opens. Open View as user from Admin › Workspaces.
- Deleting a workspace now removes its GitLab webhooks, its Outline webhook subscription and its Slack bot token before it erases their credentials, as a disconnect does. Before, these stayed at the provider and waited under **Provider removals** for an instance admin. A removal that the provider does not confirm in the first 30 seconds still shows there, so nothing stays behind unseen. A workspace that GitHub removes when its app is uninstalled still leaves its Slack and Outline removals there.

## 1.0.0-rc.9

### Minor Changes

- You can now approve feedback that was rejected. Open it from the Feedback list in Practice reviews and select **Approve after all**. Hephaestus says what it sends and where before you confirm, runs the feedback checks again, and keeps the rejection in the history.
- Ask Hephaestus now says, for the whole conversation, that Hephaestus is an AI system and which workspace uses it: "Hephaestus is an AI system that the _workspace name_ workspace uses. Its answers can be wrong, so check anything important before you rely on it." The line stays under the conversation before and after the first message, also where you can read but not ask, and a screen reader reads it with the message field. In Slack, the Home tab and the first answer of each direct message and thread say the same, naming the workspace in Hephaestus.

  Feedback cards on your Practice profile, the details of each observation, practice reviews in workspace administration, and the browser extension report now carry the line "Written by Hephaestus, an AI system. It can be wrong."

  **Operators:** Copy the description and the agent description from the current Slack app manifest template into your Slack app settings, so Slack no longer calls Hephaestus an AI assistant.

- Ask Hephaestus now uses its own name everywhere: in the API, in metrics, in settings and in the database, as the 0.95 release notes announced. "Mentor" now means only a person. A workspace's choice of model for practice reviews or Ask Hephaestus is now called a model assignment, and **AI models** names its row **Ask Hephaestus** instead of **Conversations**. Practice profiles say "observations" where they said "assessments".

  **API clients:** the conversation endpoints moved from `/api/workspaces/{slug}/mentor/…` to `/api/workspaces/{slug}/conversation/…`, with the schemas, operation IDs and fields that the 0.95 notes list. Model assignments moved from `/api/workspaces/{slug}/agents` to `/api/workspaces/{slug}/model-assignments`, with the schemas `ModelAssignment` and `ModelAssignmentRequest` and the purpose type `ModelPurpose`. These values changed as announced: the speaker `HEPH` is `ANSWER`, the feedback location `HEPH` is `APP`, the wait reason `FREE_HEPH` is `CAPACITY`, the purpose `MENTOR` is `CONVERSATION`, the usage source `MENTOR_TURN` is `CONVERSATION_TURN` and the notification `MENTOR_DIGEST` is `WEEKLY_DIGEST`. The problem types `mentor-lease-lost`, `mentor-turn-stopped`, `mentor-refused`, `mentor-rejected` and `agent-binding-slot-mismatch` are now `conversation-lease-lost`, `conversation-turn-stopped`, `conversation-refused`, `conversation-rejected` and `model-assignment-slot-mismatch`. New configuration audit entries for model assignments have the type `MODEL_ASSIGNMENT`. Entries written earlier keep `AGENT_BINDING`, because the audit log never changes. The workspace fields `practiceReviewAutoTriggerEnabled` and `practiceReviewManualTriggerEnabled` are now `practiceReviewEventEnabled` and `practiceReviewRequestEnabled`. In a personal-data export, the conversation stores are named `conversation`, `conversation_entry`, `conversation_turn`, `conversation_entry_feedback_copy` and `conversation_entry_tool_result_copy`.

  Slack answers and their feedback buttons keep working.

  **Operators:** Install this change in the stopped window before the 1.0.0 cut. Stop every runtime role before the migration, then start only the upgraded roles. The migration renames the conversation and model-assignment tables, so an old server cannot run beside a new one. The metrics `mentor.turn.*` (Prometheus `mentor_turn_*`) and `mentor.live.streams` are now `conversation.turn.*` and `conversation.live.streams`, the `surface` label value `mentor` is `conversation`, the email delivery `kind` tag `mentor_digest` is `weekly_digest`, the rate-limit `bucket` tag `mentor-turns` is `conversation-turns`, and the log events `mentor.turn.ended`, `heph.turn.tool_call` and `heph.turn.model_call` are `conversation.turn.ended`, `conversation.turn.tool_call` and `conversation.turn.model_call`. The shipped alert rules and dashboards already use the new names, so update your own queries. Outside the chart, rename `HEPHAESTUS_MENTOR_TURN_*` and `HEPHAESTUS_RATE_LIMIT_MENTOR_TURNS_*` to `HEPHAESTUS_CONVERSATION_TURN_*` and `HEPHAESTUS_RATE_LIMIT_CONVERSATION_TURNS_*`, and `hephaestus.mentor.*` settings to `hephaestus.conversation.*`. `HEPHAESTUS_MENTOR_CONVERSATION_RETENTION` stays retired: use `HEPHAESTUS_FEEDBACK_RETENTION`. The chart values do not change.

- Three new alerts warn you before capacity runs out. `HephaestusPostgresConnectionsHigh` fires when the clients of one PostgreSQL instance hold more than 90 % of the connections that ordinary roles can use for 15 minutes, before PostgreSQL refuses new connections. It reads the metrics of the database exporter, so it needs `postgresql.metrics.enabled`. `HephaestusServerRestarting` fires when a server container restarts three times in an hour, in any namespace. `HephaestusNodeMemoryLow` fires when a node has had less than 10 % of its RAM available for 15 minutes. These two read kube-state-metrics and node-exporter, which the chart's own monitoring stack does not run. No operator action is needed: a Prometheus that already loads the chart's rule file picks them up, and each has a row in the runbook.
- The chart can now set the historical backfill and the daily email budget, which the admin docs already described but a Helm install could not change. `config.sync.backfill.enabled`, `batchSize`, `rateLimitThreshold` and `intervalSeconds` set the backfill of issues and pull requests after the recent sync. `config.email.rateLimit.dailyCapacity` and `optionalDailyCapacity` set how many emails, and how many optional emails, the instance sends per day. The defaults are unchanged.
- The chart no longer ships the `preview` profile, which no release workflow used. Use `dev.yaml` for a disposable cluster.

  **Operators:** If a Helm command gives `profiles/preview.yaml`, give `profiles/dev.yaml` or the profile of your cluster instead.

- A question to Hephaestus now tells the app more about where it stands. While Hephaestus answers, the app can tell whether it is still starting or already working on the answer. It also knows how many attempts a question gets. When an answer fails, the app learns why: the question waited too long to start, Hephaestus ran out of attempts, the model stopped answering, or the person's data was erased while Hephaestus answered.
- The new `HephaestusDatabaseNearVolumeSize` alert warns when the database holds more than 80 % of the bytes of the bundled PostgreSQL volume. It works with the bundled monitoring stack, because it needs no kubelet metrics. It is an approximation: the WAL, temporary files and the filesystem also take space, so the volume can be fuller than the alert says. The server reads the database size every five minutes as `database_size_bytes`, and the chart gives it the volume size from `postgresql.persistence.size`. With an external database, the alert fires only when the server cannot read the database size.
- A review composition keeps its claim decision when its sandbox continues on another server replica. The decision is stored in PostgreSQL, so a stopped server no longer loses it.

  **Operators:** Before the first upgrade, drain active review compositions as **Drain legacy review compositions** describes. Later upgrades use normal rolling updates. Set `server.databasePool.maximumPoolSize` to `auto`, or raise an explicit value to the chart's validated floor. Keep the derived PostgreSQL connection budget.

- The server now refuses to start without its system encryption key and its credential encryption key, in every profile. The message names the missing setting.

  A container of the server image that sets no `SPRING_PROFILES_ACTIVE` now refuses to start, instead of starting with the image build's profile.

  **Operators:** A deployment through the chart already sets both keys and its profile, and needs no change. A server outside the chart must set `HEPHAESTUS_SECURITY_ENCRYPTION_KEY`, `HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY` and `SPRING_PROFILES_ACTIVE`. The `e2e` profile no longer supplies default keys.

- Erasure recovery after a database restore now reapplies workspace purges and disconnects, not only person erasures. The `erasure-recovery` profile turns background work off, and startup stops if anything turns it on again.

  **Operators:** A recovery manifest now uses version 3 and lists `disconnects`, `workspacePurges`, `collectionErasures` and `messageDeletions` beside `people`; a manifest of version 1 or 2 stops startup. After each of these erasures, save its IDs in the restricted incident record. The server logs `workspace.purged`, `connection.erased`, `outline.collection_erased` and `conversation.message_deleted` events as a cross-check. See Reapply erasure decisions before processing resumes in Backup and restore.

- Feedback that Hephaestus posts on GitHub and GitLab now carries a signed provenance record in a hidden line of each comment. The record says that Hephaestus generated the words, when, with which release and which model, and it names no person and no workspace. Your instance publishes the keys that check it at `/.well-known/hephaestus-provenance-keys.json`, so any tool can confirm that your instance signed the record. The signature alone does not show that the words next to it are unchanged. Feedback on practice pages and in conversations does not carry a record yet. The system key seals the signing key, so the system key's backup and rotation cover it. The record names the model that wrote the feedback, so anyone who can read a comment can see that model's ID.
- **Your reports** now shows your whole report and, where a saved copy is available, the issue as it was filed, including a private issue. The admin console now lists every report, not only those off GitHub: **Needs you**, **On its way**, **On GitHub** and **Closed** use the same statuses that reporters see, with the route, the reason, the issue and its text.
- A server no longer runs out of Git cache space while it reviews or loads a conversation's repository. The Git cache volume now keeps room for one snapshot for each review and each conversation load that a server runs at once. The server's eviction budget is the rest. Before, the budget was the whole volume, so running reviews could fill it and Kubernetes evicted the server.

  **Operators:** a new value, `server.gitCache.snapshotLimit` (default `2Gi`), sets the most disk that one snapshot may use. A snapshot is a review's checkout with its history, a conversation's context load, or a scan. A larger repository is refused whole. Before, the server allowed 8 GiB. A review or a conversation can no longer use a repository of 2 to 8 GiB until you raise `snapshotLimit`, and the chart still renders. Check your largest repositories before the upgrade.

  The chart refuses a `server.gitCache.sizeLimit` that leaves less than 1Gi beside those snapshots. Its message names the size that fits. If you set a small `sizeLimit`, raise it, and the server's `ephemeral-storage` limit with it. Or lower `snapshotLimit`.

- GitLab Community Edition and the GitLab Free tier now deliver changes without a wait for the scheduled sync. These tiers have no group webhooks, so Hephaestus registers one webhook on each monitored project instead. It adds the webhook of a newly monitored project and removes the webhook of a project it no longer monitors at the next sync, replaces a deleted or disabled webhook within 6 hours, and removes every webhook when the GitLab connection is disconnected through the API. When a workspace is removed, its GitLab webhooks stay until you delete them; see [GitLab without group webhooks](https://docs.hephaestus.build/admin/connect-gitlab#gitlab-without-group-webhooks). Before, the group webhook failed, no event arrived, and each sync ran the workspace setup again.

  If GitLab refuses the group webhook and every project webhook, the GitLab page of the workspace now shows **New work shows only after a sync**, and workspace admins get an email. Give the token the Owner role on the group, or the Maintainer role on its projects. Hephaestus tries again every 6 hours and clears the notice when a webhook works. A project webhook needs the Maintainer role. It does not send member, subgroup, and project events, so those changes, and new projects, show after the next sync.

  **Operators:** Install this change in the stopped window before the 1.0.0 cut. Stop every runtime role, then start only the upgraded roles. Do not run old and new servers together during this change: an old server cannot read a connection that records a refused webhook or a project webhook.

- Issues on a second GitLab instance, or on a GitHub Enterprise Server beside github.com, now keep their own issue types. Before, the second instance's sync overwrote the first instance's issue types, and the second instance's issues showed no type.

  **Operators:** Stop every role before this upgrade, as **Stop every role before issue types become unique per organization** describes. The previous server cannot read the new issue type keys.

- You can leave a workspace under **User settings → Workspaces**. Sync with GitHub or GitLab does not bring you back; a workspace admin can, with **Add back to workspace** in your row under **Members**. The last owner of a workspace cannot leave it. When a removal, a demotion or a leave would leave a workspace without an owner, Hephaestus says so in plain words, and API clients get the problem type `workspace-owner-required`.
- The instance and workspace model APIs now say whether each model can run, or the first reason it cannot: no price, connection off, model off, output limit unknown, or not shared with any workspace. Both answers come from the same rule that decides whether a model can be turned on.
- Members now shows the same review scope as Review settings. With **All eligible members** selected, every eligible member reads **Included**; before, every member read **Excluded**. A member who is not eligible for practice review, such as a hidden member, reads **Excluded**. The Review settings preview also stops counting a selected person who is no longer eligible. The member search field now has a label for screen readers.

  **API clients:** a workspace membership no longer has `reviewSelected`. The new `inReviewScope` tells whether the people part of the review scope includes the member: the member is eligible, and the people scope is all eligible members or selects them. It is not the saved selection. To read the saved selection, read `reviewScope.accountIds` from `GET /workspaces/{workspaceSlug}/practices/review-settings`.

- A model provider outage no longer uses up a review's retries. When the provider answers none of a review's calls, or limits their rate, the review waits with a growing interval and tries again. If the provider stays unavailable for too long, the review closes as Partial with the stop reason _Provider unavailable_. The limit is two hours from the submission, for the measurement and the feedback composition together. The review keeps its admitted results and makes no claim about the work. An error that the provider answers still uses a retry. `agent_job_infra_retry_requeued_total` keeps counting each wait, with the cause `provider_unreachable` or the new cause `rate_limited`, and `HephaestusReviewUnreachable` fires for both.

  **Operators:** Stop every role before this upgrade, as **Stop every role before recording provider-unavailable reviews** describes. The previous server cannot read the new stop reason. To change the two-hour bound, set the optional `hephaestus.agent.capacity.model-outage-window`.

- While a setup step is still open, your Practice profile starts with **Get started**. It lists those steps, such as your AI choice, the accounts your workspace needs, and the review itself, then ways to learn the page. Each step comes from your real state: it is done only when it has happened, and the list goes away once every step is done. Select its heading to hide it. While a step is open, **Get started** under **You** in the sidebar opens it from any page.
- The guided tour on your Practice profile now points at the real page. It lights each part of your own page and explains it beside it, and it opens the real panels for practice groups, practices, reviews and Practices across the workspace over an example that is marked as one. On your first visit, the page offers the tour once; select **Not now** to close it, and **Take the tour** to start it again. "How to read this page" is gone: each part of the page now explains itself in an (i) beside it, including who can see the page. On a shared computer, each person who signs in gets their own first-visit offer and their own place in the tour.
- GitHub repository discovery no longer holds workspace or connection locks while GitHub answers. You can pause or reconnect during discovery. An answer from the earlier connection is discarded, so it cannot change the current repository list.

  **Operators:** Stop every server before this upgrade, then start the new release. Repository access events must advance the same revision on every replica. See _Stop every role before the repository enumeration upgrade_ in the migration guide.

- The public REST API leaves out a value it does not have instead of sending `null`. This holds for every response of the public operations, and for the shared types that they return wherever else those types appear, such as item references and account references. Clients in any language read these responses with the generated types.

  **Operators:** Update custom API clients that compare these fields with `null`, so that they treat an absent field as missing. The migration guide lists the step.

- Workspace admins can now remove a member on **Members**. The **Remove from workspace** action in each row asks first. **Add back to workspace** undoes it and gives the member back the role they had. Admins can remove admins and members; only an owner can remove an owner.
- Workspace admins can replace the Outline API key under **Administration → Integrations → Outline → Replace API key**. The connection, its collections and its mirrored documents stay. Before, the page said to disconnect and connect again, which erased the mirror. Hephaestus refuses a key of another Outline team.
- Workspace admins and owners can resume a suspended workspace. It stays in their workspace switcher, and its settings offer **Resume workspace** and deletion. Instance admins reach the same settings through **Open administration** on the workspace's row. Members still do not see a suspended workspace.
- Reviews can continue safely after a server restart. Hephaestus reuses verified frozen inputs when preparation finished. If preparation was interrupted, a fresh attempt starts without overwriting the earlier snapshot.

  **Operators:** The chart now counts the capture lease, preparation lock and publication transaction for each review, plus boot work. Use the automatic database pool size or increase a fixed size to the minimum that the chart reports.

- Failed reviews and conversation turns now have a failed run outcome. Timed-out and cancelled work keeps its own outcome, and evidence refusal keeps its recorded reason. A review keeps the run that measured it after its composition starts, and deletes that run with the review.

  **Operators:** Stop every role before this upgrade, as **Stop every role before recording failed and handed-off run outcomes** describes. The previous server cannot read the new run outcomes.

- When someone grants or removes the instance-admin role, or the admin or owner role in a workspace, Hephaestus now sends an email to the affected person. The other instance admins, or the other owners of the workspace, also get an email. The email names who made the change, when, and where to review it.

  Roles read from the first member list of each GitHub or GitLab connection send no email, including changes for people already in the workspace. A replacement connection starts with a silent first import too. Later grants and role changes send an email and name the sync.

  An elevation that you make to your own account also sends an email; lowering your own role sends none. A member who joins or leaves without the admin or owner role sends none. Only the first bootstrap administrator of a fresh instance is silent. The general email "Your instance admin access changed" is no longer sent.

  The upgrade closes queued copies of the previous general notice and keeps completed email receipts. A send whose outcome is unknown is not repeated.

  Security notices addressed to other people remain after an account is erased, with the erased identity removed.

  **Operators:** Install this change in the stopped window before the 1.0.0 cut. Stop every runtime role before the migration, then start only the upgraded roles. Use the stopped upgrade procedure. Do not run old and new servers together during this change.

- The run gauges show why work waits. For each kind of run and each band, the server now reports the runs that have not ended by state, the runs that can start now, how long the oldest one has waited, and how long a claim waited after its run became due. A run that waits on a spent model budget or for sandbox room is counted as held, so a paused workspace no longer reads like an idle instance. A run that no claim may take, such as one of a suspended workspace, no longer counts as waiting. `HephaestusAgentQueueStalled` now names the band that waits, and the new `HephaestusInteractiveRunWaiting` warns when a conversation turn that can start has waited for a minute.

  **Operators:** the meters `agent_queue_depth`, `agent_queue_running`, `agent_queue_held`, `agent_queue_oldest_age_seconds`, `agent_queue_health_sampler_failures_total` and `agent_job_claim_latency_seconds` are gone. `agent_run_runs`, `agent_run_due`, `agent_run_oldest_due_age_seconds`, `agent_run_sampler_failure_total` and `agent_run_claim_wait_seconds` replace them. The bundled alert and dashboard read the new names. Change your own queries, alerts and dashboards that read an old name; the migration guide maps each one.

- The server now records how each sandbox ended, so you can tell an out-of-memory kill, an eviction or a deleted Pod apart after the sandbox is gone. When the server deletes a sandbox, it logs `agent.sandbox.ended` with the sandbox, the last run that it served, the exit code, the Kubernetes reason and the restart count. The new metric `agent_sandbox_ended_total` counts each end by sandbox kind and reason. It replaces `sandbox_exits_total`, which an earlier release note announced but no release emitted. The record holds no output of the sandbox.

  To read the Pod's status, the chart's server Role now grants `get` on Pods in the sandbox namespace, and nothing more on Pods. The person who installs the release must hold that permission too. The built-in `admin` ClusterRole, which [Run on a managed cluster](https://docs.hephaestus.build/admin/managed-cluster) asks for, already grants it, so a release installed as that guide shows needs no action.

- Sandbox calls can move between ready server replicas without losing an active review's claim or prepared inputs. The gateway no longer pins a sandbox to one server by client IP.

  **Operators:** Before the first upgrade, drain active reviews as **Drain legacy reviews before removing gateway affinity** in the upgrade guide describes. Later upgrades use normal rolling updates. With an external PostgreSQL, Helm does not check the connection limit: size it as the sizing guide says.

- The sandbox isolation gate now fails when a sandbox can start more than 4096 processes and threads. A sandbox without that limit can use every free process ID of its node, so that no other Pod on the node can start a process. The admin guide now names the kubelet's PID limit as a sandbox prerequisite. Under gVisor, the gate cannot see the limit from inside the sandbox and does not check it.

  **Operators:** set the kubelet's `podPidsLimit` to 4096 or lower on each sandbox node before you run the gate for this release. The one-host platform already sets 4096.

- The server is no longer killed for memory under sustained load. The chart now keeps 15 % of the server's memory limit outside the JVM's budget, for the native memory that the JVM does not count. It also budgets 200 threads instead of 250 plus 8 per review. Before, the heap could grow until the container passed its limit, and Kubernetes restarted the server, which ended the reviews in flight. At the 3 GiB default the heap maximum is now about 1,914 MiB, down from 2,167 MiB. The sandbox gateway's memory for request bodies, a quarter of the heap, falls with it.

  A new alert, `HephaestusContainerMemoryHigh`, fires when a container's anonymous memory stays above 85 % of its limit for 10 minutes. It reads the kubelet's cAdvisor metrics, so it needs a Prometheus that scrapes them. The bundled monitoring stack does not evaluate it.

  Two new optional values, `server.jvm.headRoomPercent` (default `15`) and `server.jvm.threadCount` (default `200`), set these inputs. Your values need no change.

- The server now serves its API under `/api` itself, so the chart's route no longer rewrites a path. Your Gateway controller no longer needs the `URLRewrite` filter. Every public address stays the same, including the sign-in callbacks registered at your login providers. If you set `hephaestus.auth.api-base-path` to anything other than `/api`, the sign-in, GitHub App and Slack callbacks and the unsubscribe links move to `/api` below your server address: register the new callbacks at each provider. The setting `hephaestus.auth.api-base-path` is removed, because the API path is fixed.

  **Operators:** With the chart, do nothing. With your own proxy, stop removing `/api` before requests reach the server, in the upgrade window. Remove `hephaestus.auth.api-base-path` and `HEPHAESTUS_AUTH_API_BASE_PATH` from your server settings. In the `uri` tag of `http_server_requests_*` metrics, API routes now start with `/api`: update your own queries and dashboards. The shipped alerts and dashboards already use it.

- Stopping the servers for a stopped upgrade, database maintenance, a restore, incident containment or decommissioning no longer restarts PostgreSQL. The new chart value `server.stopped: true` stops the servers and keeps `server.replicas`, which also sizes PostgreSQL's connections. Before, setting `server.replicas=0` to stop the servers changed PostgreSQL's `max_connections`, so PostgreSQL restarted when the servers stopped and again when they started.

  **Operators:** stop the servers with `server.stopped=true` instead of `server.replicas=0`, in the stopped upgrade, in database maintenance, in a restore, when you contain an incident and when you decommission an instance. For the next upgrade from 1.0.0-rc.8 or earlier, whose chart has no `server.stopped`, follow _Stopped schema upgrades_: phase 1 still sets `server.replicas=0`, and every phase pins `postgresql.parameters.max_connections` to the larger of its current value and the value that the new chart derives. The pin restarts PostgreSQL at most once, in phase 1. Each release also builds its PostgreSQL image again with current security fixes, so an upgrade usually restarts PostgreSQL once when the new chart applies: in phase 2 of a stopped upgrade, while every role is stopped, or during a rolling upgrade.

- Slack channel monitoring starts only after Slack confirms the consent announcement. Channels show **Activating** while delivery is pending and **Activation failed** when confirmation fails. Check the Slack connection and bot membership, then use **Retry activation**. A retry checks for an earlier announcement before it posts another one. Messages sent while monitoring was off stay unread.

  Refusal and account-link replies in Slack direct messages now use the same durable delivery tracking as answers. Temporary delivery failures can be retried without sending a second reply after an uncertain result.

  **Operators:** Stop every server replica before you migrate and start this release. The previous release cannot read the new Slack action kinds and channel states. Follow the stopped-upgrade procedure.

- The bundled monitoring stack can now warn you when a node runs out of disk or memory. Before, it never evaluated `HephaestusNodeDiskFilling` or `HephaestusNodeMemoryLow`, even when your nodes ran node-exporter. Set `observability.stack.nodeExporters` to the IPv4 address and port of each node's node-exporter, such as `10.0.0.5:9100`. The stack then scrapes them, allows them in its network policy, and loads the node alerts. The new alert `HephaestusNodeMetricsUnavailable` fires when an address cannot be scraped, so a blocked port no longer silences the node alerts.

  To use it, make node-exporter listen on an address that the Pods reach, and allow that port from the Pod network and the cluster's node addresses in the host firewall. If you evaluate the rule file with your own Prometheus, the node rules are now in the group `hephaestus-node`. Load that group if you select groups by name, and give your node-exporter targets `job="node"` so that `HephaestusNodeMetricsUnavailable` sees them.

- Operators can rotate the system encryption key and the JWT signing key while Hephaestus keeps serving. The system key now has an optional prior key, and the server seals each stored secret again with the new key once rotation is turned on. Setting `config.auth.signingKeyNotBefore` makes a new signing key, and earlier sessions keep working until their tokens expire. Login provider secrets and AI provider keys are now bound to their own record, like integration credentials. A server started with a system key that does not open the stored keys stops at start and names the key it needs, instead of starting and refusing every sign-in. The new chart values are `config.systemKey.rotationEnabled` and `config.auth.signingKeyNotBefore`, with the optional Secret key `HEPHAESTUS_SECURITY_PRIOR_ENCRYPTION_KEY`.

  **Operators:** Stop every role for this upgrade, and keep `HEPHAESTUS_SECURITY_ENCRYPTION_KEY` unchanged. The migration Job now reads the system key to seal the stored secrets again.

- Workspace admins can connect an MCP client, such as Claude Code, to a workspace and let it read the workspace's practice configuration: practices, practice groups, review settings, monitored repositories, members' provider logins and review status. The client never sees source code, observations, feedback or conversations. Admins see each connected client in the workspace settings and can disconnect it there. The endpoint stays off until an operator sets the new optional `HEPHAESTUS_MCP_ENABLED=true` (Helm: `config.mcpEnabled`).

### Patch Changes

- Checks for active erasure requests read an index instead of every past request, so they stay fast as erasure receipts accumulate. The upgrade adds the index automatically.
- On the instance console, a provider removal that belongs to a connection now tells you to release the block in that connection's administration. It no longer says that an instance admin can release it. The settings-change log shows the same empty-state text on the instance console and in a workspace, and it no longer says "workspace settings" on the instance console.
- With more than one server replica, a review whose results reach a replica without its captured repository no longer blocks other writes to that review, or every person data erasure, while the replica fetches the repository from the provider.
- When Hephaestus raises prepared feedback in a conversation, it now either shows the feedback or says its point in its own words, not both, so you no longer read the same point twice in one answer.
- The OpenAPI description of the REST API is now valid OpenAPI 3.1, so strict client generators such as swift-openapi-generator and OpenAPI Generator read it as it is. Each tag is listed once, every response header has a type, and each enum is one named type that every operation shares. Responses are unchanged.
- The server now stops waiting for a database lock after 10 seconds, so a request that would have waited forever fails instead of hanging. Provider events, the results that a review admits while it runs, and model calls that wait too long are retried instead of being reported as failures. A provider event that keeps waiting is logged as a warning. If the final result of a review attempt waits too long, that attempt runs again, which is logged as a warning. Database migrations wait for locks without a limit. Data erasure waits for running review captures without a limit; if an erasure step waits too long for a lock, it is retried once and then stops with a recorded reason that an admin can resume. An `options` parameter in the database URL replaces this limit.
- Buttons and switches no longer flash a spinner for a quick action. A spinner shows only when an action takes longer than a second, and a button that is busy keeps your keyboard focus and cannot send its action twice.
- A review whose practices read the code changes but not the repository files now runs. Before, its sandbox could not show the changes without a copy of the repository, so every attempt failed and the review ended as a failed execution. This happened on the first attempt when a workspace enabled such practices without one that reads the files, for example Issue traceability and lifecycle on a merged pull request, and on a later attempt when only such practices were left. The review still copies no repository files for these practices.
- A review that cannot start yet now keeps its place in the queue and is tried again every 5 seconds. This happens when review calls wait for its model pool, or when its review is being changed. Before, it was put back as new work every 2 seconds, so nothing showed how long it had waited. The new `agent_run_deferred_total` metric counts these waits by reason, and each wait writes an `agent.run.deferred` log record. `HephaestusAgentQueueStalled` now sees a review that waits this way for more than one hour.
- A review no longer loses an attempt when the practice page or the conversation stops accepting its feedback while the feedback is composed. The review stops composing for that place and records why. An unexpected error while composing now ends that part of the composition with a recorded reason instead of a failed request.
- Hephaestus no longer repeats advice it already gave on a pull request or merge request. When earlier feedback on the work is still current and covers the same practice, the review stays quiet about that point, unless it has something new to say.
- Feedback composition now goes on when the answer of a model call is lost on its way to the composer. A dropped connection can cause this. The composer sends the same request again and gets the answer the server already recorded, with no second model call. Before, the request was refused, so the attempt ended and the feedback could end as not composed. The recorded answer is kept only while that composition attempt runs.
- Feedback no longer waits an extra 10 minutes when its composition takes long. The feedback composer's model calls now stream, so the model proxy no longer cuts a composition that is still writing after 5 minutes and retries it. The proxy now serves only streamed model calls from a sandbox, and it logs a provider that sends nothing as stalled, not as unreachable.
- Feedback on the practice page and in conversation is now written under the same instruction as feedback on the work: text quoted from the work, such as a pull request description, is data, and an instruction inside it is not part of the task. This makes it less likely that such text steers what Hephaestus writes.
- A connection event that arrives again after a reconnect is now skipped instead of failing. Invalid connection changes are refused before local data or state changes.
- Notes that a review prepares for your next conversation with Hephaestus no longer start with a heading such as "Problem:". Hephaestus gets each point in plain words.
- Notes that a review prepares for your next conversation with Hephaestus no longer carry internal review terms, line numbers or wording addressed to you. Hephaestus uses the notes to decide how to raise a point, and now gets them in plain words about your work.
- The web app no longer reads `TANSTACK_DEVTOOLS_ENABLED`. It never had an effect in a release image. If your environment sets it, you can remove it.
- Three admin pages link the part of the admin guide that they need: the AI models page links the steps that make a model available, the workspace AI models page links how a member's AI choice limits which model serves them, and the practice guide editor links the rules for a guide and its figures.
- When a model budget is paused because usage has no confirmed cost, the alert links the admin guide section that explains why and what repairs it.
- When a setup step needs your instance operator, the page links that step in the admin guide, so you can pass it on: setting up the GitHub App, enabling the Outline integration, updating the Slack app when permissions are still missing, and restoring the key of a token that cannot be read.
- The documentation site has a new design that matches the web app, faster search, and a Markdown copy of every page for AI assistants. Every page keeps its address. Four old addresses that only forwarded to another page no longer work: `/user/ai-mentor` (now `/user/ask-hephaestus`), `/admin/install` (now `/admin/kubernetes`), `/contributor/practice-catalogue` (now `/contributor/practice-catalog`), and `/contributor/buildpacks-cds-decision`. Update a bookmark or a link that uses one of them.
- Code in evidence, practice scripts and review details shows line numbers and a copy button. Paired passages show the Before and After versions with separate copy controls. Provider errors and stored audit data are set the same way.
- The server no longer fills its Git cache with the folders of finished reviews until Kubernetes evicts it. A finished, failed or retried review attempt's folder, which holds a full checkout of the repository, is now removed within a minute instead of after an hour, and the job's folder goes once nothing of it is left. A server restart no longer logs an error for each folder that it cleans up. A folder that stays for any reason counts against the evidence reconcile, so `HephaestusEvidenceReconcileStalled` reports it.
- When you sign in to the Chrome extension again, it signs out the previous session. A slow sign-in or an old confirmation window can no longer change a newer session or request.
- The Slack channel settings and the Outline collection settings say that Hephaestus posts no feedback in monitored Slack channels or in Outline: feedback about a channel thread or a document goes to its author's Practice profile and conversation with Hephaestus. The practice editor says when a practice's feedback can never appear on the work itself. Account deletion no longer says that Hephaestus posted feedback in Slack.
- Sending feedback to GitHub or GitLab no longer holds the developer's account while the provider answers. An erasure or an account change during a slow send no longer waits for it.
- On a fresh install the server no longer restarts while PostgreSQL starts and the migration creates its database role. It now waits until the database accepts its connection and the migration is complete, within the same migration wait (`hephaestus.database.migration-wait`, 10 minutes by default), and logs why it waits. If the database still refuses the connection after that time, the server stops with the database's reason and tells you to check the database address and credentials. The startup probe now allows two minutes more than the wait, so the server reports this before Kubernetes restarts it.
- In the dark theme, an outlined button you reach with the keyboard now shows its focus edge in the focus colour. A message's Undo button shows where your keyboard focus is. When you tab into the scrolling part of a detail panel, a screen reader now names it after the panel's title.
- Opening an observation, a review page or a practice page no longer waits on GitHub or GitLab, and no longer holds other writes while Hephaestus fetches a repository to check whether the observation is still current. Before a practice starts, before its feedback is composed and before feedback is sent, the server brings its repository copy up to date first, so a server that did not capture the work, or that cleared its copy, still checks it against the current work. If the provider cannot be reached when a practice starts, the practice is measured at the next update of the work. If it cannot be reached when feedback is sent, the send is retried. An observation that cannot be checked now says "Cannot verify now", and its note gives the time of the work it is based on. It no longer claims that its record is missing. Feedback that still cannot be checked is not sent, and workspace admins see why. The practice page and conversations do not fetch: there, feedback whose work cannot be checked is not shown. When a review could not fetch the repository, its linked work is recorded as unavailable, so a later check no longer reports the unchanged work as changed.
- A review no longer fails when this server briefly loses its database connection while the review hands in its results, for example when PostgreSQL restarts. The review asks again until the server answers or its time is up, and keeps its work, instead of ending with "The server answered the review's results with its own error."
- Repository fetches from GitHub and GitLab use HTTPS and the server's address checks.
- The GitHub App setup page now says when an instance admin declined an installation, instead of saying that it still waits for approval, and it names an existing workspace only to its members and to instance admins. Deleting the workspace of an adopted installation on a personal account now also removes that account's login and GitHub id from the installation record, and erasing the person does the same. A person's data export lists their adopted installations. An uninstall that arrives while an admin adopts the installation now removes the new workspace as well. A refused workspace owner change in the audit log now names its workspace.

  **Operators:** stop every server for this upgrade, as the migration guide describes.

- GitHub deliveries that failed while the server or its database was down are now redelivered after the outage. Before, the server asked GitHub only for the failed deliveries of the past two hours. Now a run reads back to the previous run, and a server's first run reads back 71 hours, as long as GitHub keeps deliveries. A server stopped from Friday evening to Monday morning thus loses no GitHub event. `github.webhook.unrecovered` now counts an event for two hours after its last failed attempt.
- A GitHub repository sync that times out before GitHub answers, for example while it fetches the installation token, now retries like other temporary GitHub errors. Before, it skipped the repository until the next sync without retrying. When the retries run out, the sync still skips the repository for this round and logs which repository failed and why.
- Commit link correction now runs by default for GitHub and GitLab. Existing queued emails are checked against the provider's current account links, and each correction updates commit Activity in the same transaction. Renamed GitLab accounts keep their identity when another account reuses an old username. You can still pause the job with `config.commitIdentityResolutionEnabled: false`.
- The GitLab issue type sync no longer fails when another GitLab instance that Hephaestus knows has a group with the same path.
- Updating a review, a feedback record, a practice or an agent run no longer delays other writes that refer to that record until the update commits. Database checks that only validate an update now run after the write.
- Every HTTPS response now carries one `Strict-Transport-Security` policy. The server sends it on its own responses, webhooks and sign-in callbacks included, and the chart's route adds it only to the web app's pages. The policy that browsers keep stays 30 days.
- The server's database sessions now end a transaction that has been idle for 60 seconds, so a stuck request or task can no longer hold its locks and a connection indefinitely. The work stops with an error that names the cause: a provider event is retried a few times and then kept as a dead letter that you can replay, and a person-data erasure step stops until you resume it. None of this is recorded as a result about anyone's work. An `options` parameter in `DATABASE_URL` replaces this limit and the 10-second lock wait limit.
- When you type a base branch, a GitLab access token or a message to Hephaestus with an input method, such as for Japanese or Chinese, pressing Enter to confirm a conversion no longer adds the branch, checks the token or sends the message early, in Safari too. In browsers that support it, Hephaestus now follows the text size you set in your system settings.
- The instance usage console now warns when a workspace's usage has unavailable cost, as the workspace usage page already did. Open a workspace's usage details to see how many uses the totals leave out and where to set the missing shared-model rates.

  Both model tables now show the status that Hephaestus decides for each model. A workspace model with no price now shows **Price missing**, as an instance model already did.

- On an instance that has not enabled Outline or Slack, the integration's page now says so and points to the setup guide, instead of offering a connect form that fails with a generic error.
- A late or redelivered provider event no longer brings back older state. A milestone keeps its newer title, state and due date. A GitHub review thread that you unresolved stays unresolved when the earlier "resolved" event arrives late, so feedback about unresolved review threads reads the current thread. An older Slack opt-out that arrives after you opted back in no longer undoes your opt-in or erases the messages you shared after it.
- Your Practice profile opens faster. Pages that show feedback, practice guides or conversation answers now load the formatted text renderer only when they show formatted text, instead of with the page.
- GitHub organization, team and collaborator changes now reflect what GitHub reports when Hephaestus processes them. A delayed or repeated notification can no longer bring back a membership or a permission that was removed after it. A team's removal from a repository now shows after the next sync.
- The old `/mentor` address no longer redirects. A bookmark or an older Slack or email link to it shows the page-not-found screen. Open Ask Hephaestus from the sidebar instead.
- The chart's monitoring stack now runs VictoriaMetrics and vmalert v1.156.0.
- Every link that opens a new tab now shows the outbound icon and tells screen readers "(opens in a new tab)". This includes the header, the footer, the about and landing pages, contributor and repository cards, the GitLab token help, and links in your instance's privacy notice and imprint. In the instance catalog, a screen reader now hears "Saving" and the group or practice name when a change takes longer than a second.
- The "No workspace" page says how people join: members come from GitHub or GitLab, so ask whoever manages your organization or group to add you. It no longer suggests that an instance admin can add you.
- The server log no longer records the text of a GitLab merge request comment that starts with `/hephaestus`.
- During a rolling update, a replica that runs the older version no longer fails on outbox actions that a newer replica wrote. This covers new kinds of action and new variants of an existing kind, such as an email of a new notice or a new send action for a feedback. The older replica leaves those actions as they are: it does not carry them out, end them or count them in the backlog gauges. Supported actions in the same lane still wait behind them, so each lane keeps its order. No operator action is needed.
- A review of an Outline document that was deleted in Outline now stops because the document was removed. Before, it said that Hephaestus could not see the document.
- A completed personal data erasure stays complete. The database now refuses any change to its state, whatever path writes it.
- Feedback on whether a pull request ships tests, keeps its tests honest, and documents its public API is withheld less often. A statement about the change itself, such as "the diff contains no test file" or "no test in the same change", no longer counts as a claim about the whole repository that needs a search. When a review checks whether anything else in the repository uses or tests the changed code, it now gets a ready search for the changed names, so a claim that nothing uses them is backed by that search.
- Practice lists use fewer database reads as the list grows. Version differences and creator names keep their existing meaning.
- Each practice in a review now also has an input-token budget, so a practice that keeps rereading large files can no longer run up the cost of a review. `PRACTICE_REVIEW_PRACTICE_INPUT_TOKENS` (`hephaestus.practice-review.practice-input-tokens`, default 342000) sets it; it counts every prompt the practice's model calls send, cached or not. A practice that spends it ends as not reached with the reason budget, and the other practices of the review go on.
- A practice review on a large item no longer risks losing its sandbox while a practice starts. Before a practice starts, Hephaestus checks that the work did not change since the review captured it. That check no longer holds the review's locks, so the sandbox's claim renews during it.
- The Practices page and the practice catalog open faster. The script editor now loads only when you open a practice's script, which saves about 1.3 MB on each first visit.
- Automatic reviews of pull and merge requests measure their practices again. Before, every practice of an automatic review could be withheld as "not ready" when the assignees changed after the work opened, as when a repository workflow assigns the author. The review then ended with no feedback. Practices of several reviews of the same repository also no longer fail to start while another review fetches that repository.
- Thirteen bundled practices now say when they apply to a change. Eight of them say it for the first time: "Keep functions small and single-purpose", "Leave the code clean and comment the why", "Log through the platform logger, not print", "Handle errors instead of swallowing them", "Validate inputs and edge cases at the boundary", "Avoid crashing on recoverable problems", "Avoid insecure defaults and over-broad permissions" and "Track generated files only when justified". When a change has nothing that one of them covers, such as no added or substantially rewritten function, no diagnostic call, or no added or modified file, the review records that the practice does not apply, instead of judging work it does not cover. Five Swift practices already recorded Does not apply on a change with no Swift file, and now also say when a Swift change applies: "Keep networking and persistence out of views", "Own SwiftUI state at the right level", "Make the UI accessible by default", "Use structured concurrency safely" and "Use adaptive colors so every appearance works". A workspace that adopted one of these practices keeps its current text and sees the new wording as a catalog update to accept or decline.
- The product feedback private repository now stays out of every workspace. An installation that covers all repositories no longer adds it, and a workspace admin cannot add it. If a workspace already monitors it, or monitored it before, Hephaestus removes it after the upgrade, with a repair every 15 minutes until that succeeds. This deletes rows: that repository's mirrored issues and comments, the Activity that each of those workspaces recorded from it, and the text of its work items. The issues stay on GitHub, and reports and filings are not affected. A private repository that you replace can be monitored again, so check who could then see it.
- Slow GitHub destination checks no longer block other report filing work. Pausing filing, changing the destination or keeping a report private during a check takes effect before the report is filed.
- The rate limits on sign-in, session refresh, account deletion, data exports, conversation turns, review requests, sync triggers, public Activity and browser reports now have one default each, in the shipped application configuration. If a limit is missing from the configuration, or its environment variable is set to an empty value, the server refuses to start and names every missing setting. Before, a missing limit fell back to 20 requests a minute without a warning, which for account deletion is far looser than the intended 3 an hour. The environment variables that set the limits are unchanged.
- After a stopped window deletes the sandbox claims, reviews and conversations start again on the server's first sandbox reaper pass. Before, a ready sandbox whose claim was gone kept its review or conversation waiting until the sandbox's shutdown time. The metric `agent_sandbox_reaped_total` counts these sandboxes with `reason="lost"`.
- The pull-based reconciler now checks `server.stopped` before a stopped major upgrade, and it starts the target with the server count from your site values. From a chart without `server.stopped`, such as 1.0.0-rc.8, it still accepts zero server replicas. The installed tooling runs each cutover. A cutover that tooling from 1.0.0-rc.8 or earlier runs still starts one server, so after it, apply the target chart again with your site values and the recorded server count.
- Repository scans no longer block other requests in the workspace while Hephaestus fetches the repository from GitHub or GitLab, and scans and review jobs no longer hold database connections during that fetch.
- A conversation message that a developer deleted, and an Outline collection that an admin erased, stay erased after a database restore. Erasure recovery now erases them again, with every summary that read the message.
- A provider or database outage no longer fills the log with errors. Each retry of a failed provider event logs a warning with its delivery count, and a scheduled job that fails on a transient outage logs a warning, because its next run retries it. An error marks only the final outcome: a provider event that becomes a dead letter, or a failure that a retry cannot fix.
- A pull request review that withholds all its practices because they are not ready no longer shows a failed job or uses up an attempt, also after a server restart. The job completes without starting a sandbox. The review ends as Partial, and each practice shows its own reason: the work changed, or something the review needs was not ready. A practice whose required evidence could not be captured now gets the same reason as other practices that were not ready, so the next review of the work measures it again.

  A review whose unmeasured practices were all withheld on purpose, for example one for its role and one because it was not ready, now ends as not ready. When the review settings changed while every such practice waited, the review says so. It no longer says that the review did not record an observation for every selected practice. That message now appears only when a run or the check of its results left a practice without an observation. The alert for incomplete reviews does not count reviews whose settings changed while they waited.

  When a server restart interrupted a review after it had verified some practices, the next attempt lost those results: the review failed, and their feedback was never written. The next attempt now keeps the verified results and composes their feedback.

- A review that you request no longer starts beside the review of a newer push. If the pull request changes while Hephaestus reads it, your request asks you to request the review again, and a scheduled review batch reviews the newer version on its next run.
- Reviews that work activity starts, and reviews that a member requests from Hephaestus or with a comment, no longer block other reviews and changes in the same workspace while Hephaestus reads the work from GitHub or GitLab. These requests also no longer hold a database connection during that read.
- The `review.started` diagnostic no longer carries `context_loop_only`. The field was always false: a sandbox runs in one container, so no context volume belongs to the review loop alone.
- The upgrade now checks that the earlier closing of queued role notices still holds. If a server of the previous release queued the old general notice again because it ran beside an upgrade, the migration stops with a message instead of continuing. Then stop every role, close the open notices or restore a backup from before the upgrade that first closed them, and upgrade again in the stopped window. The stopped window stays the protection: the check sees only notices that are open when the migration runs. A database rollback past this point also stops and names the backup.
- Two new alerts warn when the agent run gauges or the outbox backlog gauges stop refreshing: `HephaestusAgentRunsUnsampled` and `HephaestusOutboxUnsampled`. Before, a stalled queue or outbox could hide behind the last healthy value and fire no alert while its sampler failed.
- Sandbox pods no longer set `HEPHAESTUS_SANDBOX_KIND`. Nothing read it, so a review or conversation runs as before.
- The sandbox isolation gate proves again that the sandbox namespace enforces the Restricted Pod Security Standard. It asks the API server to create, in a dry run, a Pod that only the Baseline level admits, and fails unless Pod Security admission refuses it. The failure line names the namespace's enforce label. A namespace that the admin guide describes passes, so no action is needed.
- Reviews of pull requests in a large repository no longer exhaust the server's memory through their model calls. Each model call from a review sandbox read the review's whole captured file list, which is many megabytes for a large repository, so several reviews at once could fill the server's memory within seconds. A model call now reads only what it needs.
- Calls to GitHub and GitLab make fewer database queries.
- Slow provider calls during workspace bootstrap and GitLab token checks no longer hold database transactions open. GitLab token checks reject stale answers after a connection or token changes, and a stalled server can no longer rotate a token that another server already rotated. Concurrent GitHub user updates release their transaction before retry backoff. A scheduled job on one server can no longer release a lock that a later run on the same server holds.
- Typing in a search box, switching a tab on Review settings, or filtering the practice catalog no longer scrolls the page back to the top. The same applies to the instance users, workspaces, teams and person data pages, the "Only this repository" filter on scans, the month switch on AI usage, and opening a card's feedback from the practice profile.
- The server log now records each account that a person deletes themselves, as the `account.deleted` event with the account ID only. Keep these events for as long as your backups: after a database restore, they name the accounts that the erasure recovery must delete again.
- The server no longer stops answering when several reviews fetch the same repository at once, as after a rollout while reviews run. Before, every request could wait for minutes, and the liveness probe then restarted the server, so the running reviews lost an attempt. A Git provider that stops answering for 60 seconds now ends its fetch. The review records the repository as unavailable, and the next review fetches it again. The new alert `HephaestusGitFetchesStopping` reports repeated stops. The server also keeps a flight recording in its temporary volume, which shows the cause if it stops answering again.
- A server restart while a review runs no longer ends the review as failed. A review that is running, and an Ask Hephaestus reply, now wait for the server to come back until their work ends, and then continue. If the server stays away longer, the review tries again in a new attempt and makes no claim about the work.
- The server image no longer ships the WebSocket and messaging libraries, which the server never used.
- Slack replies now honour the existing `HEPHAESTUS_INTEGRATION_SLACK_API_BASE` setting, as connecting a workspace already did. The setting is for tests only: the server refuses to start unless it is an `http` or `https` URL with a host, and the bot token and messages of every workspace go to the host that it names.
- After you disconnect Slack and connect a different Slack app, adding the app to a channel lists that channel for activation again.
- A Slack button press that reaches Hephaestus a second time, for example an opt-out, is acknowledged and not applied again. When `hephaestus.integration.oauth-state.secret` is not set, OAuth state tokens use their own key, derived from the webhook secret. An integration connection that a person started before the upgrade must be started again.
- When a page cannot load its code, for example after an update, it now offers Reload instead of only a link to the home page.
- A connection, conversation feedback item or Slack thread that fails no longer stops the hourly expiry of the others, or keeps other settled Slack threads from review. The server log records the failed row as `scheduled.row.failed`, and the next run tries it again.
- The team list and a team's label changes read far fewer database rows: a team's repositories and members now load in separate reads instead of one read that paired every repository with every member.
- The database now refuses a connection's activity, Outline collection or Outline document that names a different workspace than its connection. The upgrade adds these checks without stopping the server. If an existing row names a different workspace than its connection, the upgrade stops and names the row's key. Correct or delete that row, then upgrade again.
- Practice pages, feedback history and Ask Hephaestus check each repository a result names once per read instead of once per result, so they load with fewer database reads.
- Ask Hephaestus starts answering sooner when you have a long history. It now reads your recent results and feedback for a question together, instead of a few reads for each one.
- Ask Hephaestus answers again. Since conversation turns moved into conversation sandboxes, every question failed with "Hephaestus could not finish this reply" before Hephaestus answered: the server prepared the conversation's context while it held the turn's claim, so the sandbox lost the claim before it could start. The server now prepares the context without holding the claim.
- Error messages in Hephaestus are written for the person who reads them. An unexpected failure shows a short, fixed explanation instead of internal details, and a failed integration connection shows a sentence that Hephaestus wrote, not text from the provider's redirect.
- Every page loads less CSS on its first visit. The app's stylesheet is about 28 kB smaller after compression. GitHub status labels, such as the Merged label on the landing page, now show the subtle background that GitHub gives them.
- Weekly digests are queued again for people who opted in. Since digests moved into conversation sandboxes, the weekly pass stopped before it queued any digest and logged an error every 15 minutes.
- Workspace creation no longer jumps while it loads. The provider choice, the GitHub install button and the GitLab setup now show their own outline instead of a lone spinner, and the page keeps its place when the content arrives.
- A review whose sandbox cannot prepare its workspace for a reason that every attempt would meet now stops at once as a preparation failure. Such reasons are a workspace archive that exceeds its budget or that cannot be extracted, or code changes that cannot be shown. The review keeps the results that it already has. Before, the review ran again until it had used all its attempts, and it then reported a failed execution. A workspace download that a restart or network failure cuts still runs again.
- A workspace whose address starts with `providers`, such as `providers-team`, now opens normally. Before, its pages failed to load.
- On the Create workspace page, screen readers and voice control now name each provider card by the text you see on it, starting with the provider, such as GitLab.

## 1.0.0-rc.8

### Major Changes

- Hephaestus 1.0.0 is the stable release of the 1.0 candidates, with the same source and images as the last qualified candidate. From 1.0.0 on, any 1.x release upgrades to any later 1.y release, and only the Helm chart installs it.

  **Operators:** the cutover is a stopped upgrade with no mixed-version window. Follow [Upgrade to 1.0](https://docs.hephaestus.build/admin/upgrade-to-1-0): it orders the steps and names the migration entry of each change. To go back, restore the verified backup and install the previous release.

### Minor Changes

- Connections cannot reuse an app installation, hook, subscription, or Slack bot identity while an earlier removal can still affect it. Reconnecting GitLab or Outline uses a fresh hook or subscription. Pausing Outline now records cleanup before it stops receiving events, and reconciliation repairs a lost wake or failed removal.

  Instance admins can review unresolved removals, including those whose workspace was deleted. They can confirm removal at the provider and release the exact block. Each release records its actor and confirmation. Workspace-only admins can see their connection's pending repairs and cannot release them.

  **Operators:** pending OAuth requests must restart after this upgrade. Credential erasure keeps its existing deadlines. Unresolved removals retain pseudonymous provider identifiers for integrity and security until resolution or an audited admin release. Check **Provider removals** after upgrading or changing provider credentials. A timed-out deletion can require manual confirmation even when the provider no longer lists the resource.

- Account deletion is immediate. When a person deletes their own account, Hephaestus erases it as soon as the deletion is saved, instead of after a 48-hour wait. The hourly job retries an erasure that did not finish. Hephaestus no longer sends the "scheduled for deletion" email. The setting `hephaestus.auth.delete-cooldown` (`HEPHAESTUS_AUTH_DELETE_COOLDOWN`) is gone; remove it from your configuration.
- The self-service data export now holds what you wrote and received in every workspace. It includes your conversations with Hephaestus: your messages, its replies and its weekly digests. It also includes the feedback delivered to you, with the notes posted on your work, and every response you gave to feedback. Withdrawn feedback keeps its dates without its text, as in the app. Tool results in your conversations, observations and undelivered feedback stay with the privacy contact. The file's `schemaVersion` is now `2.2`.
- Workspace admins now see a developer's answer to feedback and, for a disagreement, its explanation. A developer's rating and their other notes are no longer shown in the feedback sheet, and a rating without an answer is not shown at all. The time of an answer is when the developer gave it, also after they change their rating. For API clients: the feedback detail of a workspace admin, and the answers to its recheck and retry, replace `response` with `answer`. `answer` holds `resolution`, `createdAt`, and `comment` only for a disagreement, and it is `null` when the developer gave no answer.
- An admin's passkey verification now opens protected admin access for six hours, not for the whole seven-day session. After six hours, Hephaestus asks the admin to verify a passkey again; the session and member access continue. Sensitive actions still ask for a verification within the last five minutes.

  Operators can change the window with `config.auth.passkeys.adminMaxAge` (`HEPHAESTUS_AUTH_PASSKEYS_ADMIN_MAX_AGE`).

- A review whose server stops is now picked up again by any server replica within one lease, and never by two. Each review attempt holds a lease on the database clock, and only the server that runs the attempt renews it. A review that waits for a sandbox, a drain, or another replica is offered fairly: requested and event-driven reviews before scheduled ones, then the workspace with the fewest running reviews, then the oldest. A scheduled review that waits ten minutes is offered with the requested ones, so it never waits behind them for long.

  **Operators:** the retry limit is now `hephaestus.agent.capacity.review-retries`, still set by `AGENT_MAX_RETRIES`. `hephaestus.agent.max-retries` is gone. The `HephaestusReviewWorkerLost` alert is now `HephaestusReviewHolderLost`, and it reads `agent_run_reaped_total`, and the new `HephaestusAgentRunReaperFailing` alert fires when the reaper keeps failing to take back an expired lease. The `agent.job.orphan.*` and `agent.job.zombie.reaped` metrics are gone. Stop every role for this upgrade; see the migration guide.

- Instance admins can now block an account and unblock it again under **Instance administration → Users**. Blocking signs the person out everywhere at once and refuses every later sign-in, so signing in again through GitHub, GitLab or another linked provider no longer undoes it. The person sees that an admin blocked the account. Unblocking lets them sign in again and sends them a security notice by email when the account has a verified address. You cannot block yourself or the last active instance admin. Both actions need a recent sign-in and appear in the audit log as **Account blocked or unblocked**.

  The `auth.token.refresh.result` counter uses `result="inactive"` for an account that cannot sign in, instead of `result="suspended"`. Update custom metric queries that use the old value.

- GitLab and Outline webhook registration now uses the configured API origin, which is the chart host. Receiver paths stay outside the `/api` prefix.

  **Operators:** Remove `WEBHOOK_EXTERNAL_URL` and `hephaestus.webhook.external-url`. If the previous full receiver base differs, including its path prefix, record and remove this installation's old GitLab group hooks during the stopped upgrade. After upgrading, run GitLab workspace synchronization. Outline collection synchronization replaces a subscription at a different address automatically. Follow the migration instructions before upgrading.

- **Operators:** Set `config.auth.bootstrapAdmins`, `config.auth.browserExtensionIds`, `config.auth.passkeys.allowedOrigins`, and `config.outline.allowedOrigins` as YAML arrays. Use `[]` for an empty list. Comma-separated strings are no longer accepted.
- With `sandbox.enabled`, the chart installs a sandbox template for each kind of agent sandbox: review and conversation. It also keeps the agent image on each sandbox node, so that a new sandbox does not wait for the image to download.

  **Operators:** on a cluster other than the one-host k3s platform, apply the release's `k3s-agent-sandbox.yaml` before you upgrade the chart. The one-host installer does this for you.

- A new job corrects commit links from GitHub's own answer for each email on a repository. It is off by default: set `config.commitIdentityResolutionEnabled` to `true` in your Helm values to run it. It replaces a link that GitHub contradicts, and it clears a link when GitHub says that no account owns the email. Each changed link is recorded for 90 days. The operations runbook has the steps. Load the rule file of the release to get the new alerts `HephaestusCommitIdentityResolutionStalled` and `HephaestusCommitIdentityResolutionUnanswered`.
- The review and conversation runtimes now run as JavaScript compiled during the build. Custom practice programs can still use TypeScript.

  **Operators:** Rebuild custom agent images from the updated Dockerfile before you upgrade the server. The runtime requires the compiled toolkit and program child. Official releases include matching images.

- A review's feedback is now written in the review's own sandbox, in a run that follows the review's measurement, instead of on the worker. The model calls go through the same model gateway and budget as the review's own calls. The worker no longer reads `AGENT_MAX_ACTIVE_COMPOSITIONS` or `AGENT_MAX_CONCURRENT_COMPOSITIONS`, and the Helm chart no longer sets them; you can remove them from your configuration. `SANDBOX_MAX_CONCURRENT` alone bounds the reviews that one worker runs.
- Every conversation turn now runs in the conversation loop, a new Deployment that the chart runs beside the server. Any server serves any turn, and a server update no longer removes the tools of a running turn. The loop runs two replicas on different nodes where the cluster has them, and one replica in the single-node profile. `conversationLoop.replicas`, `conversationLoop.turns` and `conversationLoop.resources` set it. The turn count is now the count of the whole installation, not of each server. The single-node profile admits 31 turns, and 29 with backups on. The metrics `mentor_host_ready` and `mentor_host_turns_active` are removed.

  **Operators:** Stop every role for this upgrade. Before the migration, add `HEPHAESTUS_CONVERSATION_LOOP_SECRET` to the release Secret: run `hephaestus-keys.sh` from the release, or set the output of `openssl rand -hex 32`. Move `worker.conversationTurns` to `conversationLoop.turns`, because the chart refuses the old value. `HEPHAESTUS_WORKER_CAPACITY_MENTOR_MAX` is removed.

- Conversation turns now run in their conversation's sandbox through the same gateway and lease as practice reviews. Commands, search, and context tools run in that sandbox's container. Answer updates reach the app through the live hub.

  **Operators:** Stop the old conversation loop and drain the servers before this upgrade. Remove the old loop and runtime settings as described in the migration note. Rename `conversationLoop.turns` to `sandbox.conversationTurns`. The chart counts the actual conversation template requests and removes the old tools-Pod, isolation-probe, and loop reservations. Run the sandbox isolation gate before enabling work.

  Automatic turn capacity now fits the declared CPU and memory budget at steady state and during a drained upgrade. The small profile admits eleven turns with backups and fourteen without them, alongside five review slots. It keeps the current template requests; workload peaks have not been measured yet.

  **Operators:** `auto` requires `sandbox.budget.cpu` and `sandbox.budget.memory`. The small profile supplies them. Managed clusters have no assumed budget: enter the allocatable CPU and memory assigned to the release before selecting `auto`. An explicit count is checked whenever a budget is supplied, and an oversized count stops chart validation. Finish review work before the upgrade's transient peak.

  Idle warm conversation sandboxes yield to queued conversations when all physical slots are occupied. A turn count of zero stops new turns. A busy erasure fence asks the sandbox to retry instead of abandoning its answer. Context loads acquire a capture session only after a load permit is available, and their response task stops at the turn's work deadline.

- Hephaestus now runs a conversation's commands in a tools Pod of their own. The conversation loop reaches it over the network, and the server no longer opens a shell in any sandbox Pod: the server's Role in the sandbox namespace drops `pods/exec`. The chart adds a network policy there, so that only the conversation loop reaches a tools Pod, and a tools Pod still reaches nothing. The release's agent image and server change together, as every release's do.
- Weekly digests now include a short model-written recap in your conversation. The recap follows your AI choice and the same evidence checks as other answers. Slack and email notes are queued only after the answer is ready.

  **Operators:** Drain and stop the servers before this cutover, and deploy matching server and agent images for runtime contract 19. Weekly digests share conversation capacity; a zero turn count stops both requested turns and digests. See the migration note for the stop, backup and rollback procedure.

- Email is sent at most once. Each notification email keeps one Message-ID across retries. If a mail server connection breaks after the message was handed over, or a server stops while it sends, Hephaestus no longer sends a second copy: the email ends as not confirmed. A retry now happens only when the mail server proved that it did not take the message. Before every retry, Hephaestus checks again that the recipient still wants the email. The test email in **Instance settings → Email** can report the new outcome **Not confirmed**. Operators can watch every delivery in the `action.ended` metric and in the new `agent_action` table, which deleting an account clears.
- Person data erasure now waits for review sandboxes and their gateway archives to be removed before it acknowledges evidence removal. Erasure can release an attempt whose preparation is waiting for capture admission.

  **Operators:** stop the old workers. Before starting the new workers, remove their remaining sandbox claims with foreground deletion. Follow the [Planned node maintenance guide](https://docs.hephaestus.build/admin/maintenance#planned-node-maintenance). Existing claims keep their old expiry policy. New claims wait for sandbox and Pod termination before expiry deletion completes.

- A review attempt's sandbox can now reach any server replica. A server that did not capture the attempt rebuilds its evidence from PostgreSQL and its own Git mirror, and checks every checkout against the recorded commit, tree and digest before it uses it. A checkout that cannot be verified ends the attempt as a capture failure, never as missing evidence. Person erasure and workspace purge no longer wait for the server that holds a copy, so a server that a rolling update replaced no longer blocks an erasure. Servers check for erased copies every 30 seconds and after an erasure notification. A runtime-held copy or a failed removal can delay physical deletion. Cleanup retries until it succeeds, and a stalled cleanup raises an alert.

  Two new alerts watch this, with no action needed to install them: `HephaestusEvidenceReconcileStalled` and `HephaestusCheckoutUnverified`. The production operations runbook gives their response. The Git cache volume now also holds the checkouts that a server builds for other servers' captures.

  Practice programs keep their executable permissions when another server rebuilds a review’s inputs.

- Each release now includes the Chrome extension as `hephaestus-chrome-extension-X.Y.Z.zip`, signed and attested like the k3s bundle. You can verify the package and give it to your users before the extension is in the Chrome Web Store. The admin and user guides describe how to verify it, load it in Chrome, and allow each user's extension ID.
- Operators with an external VictoriaMetrics can keep its dashboards in step with each release. Set `observability.dashboards.namespace` to its namespace and mount the release's dashboard ConfigMap in that workload.
- Feedback is erased 400 days after delivery, or after it was written if never delivered. A practice result is erased 400 days after it was recorded, once no kept feedback cites it. **Operators:** existing installations get the 400-day default on upgrade, so the first daily run after the upgrade irreversibly erases every older feedback and result. To keep them longer, set the Helm value `config.feedbackRetention` (environment variable `HEPHAESTUS_FEEDBACK_RETENTION`), for example `P730D`, before you upgrade. This value also sets the conversation retention and replaces `config.conversationRetention`, which the chart now rejects. The server refuses to start while the old `HEPHAESTUS_MENTOR_CONVERSATION_RETENTION` is set.
- The chart no longer accepts a broker consumer prefix or an inactivity timeout. Provider events and replay use the PostgreSQL inbox and its scope leases.

  **Operators:** Remove `config.durableConsumerName` and `config.consumerInactiveThreshold` from every values file before upgrading. Complete the provider inbox cutover in the migration instructions. The chart refuses the retired keys.

- GitHub App installations now follow the workspace creation policy. Under the default `ADMIN_ONLY` policy, a new installation waits in **Instance administration → GitHub installations** until an instance admin adopts it; adopting creates its workspace with that admin as the owner, and the audit log records each adopt and decline. A declined installation stays listed and can still be adopted. When GitHub returns the installer to Hephaestus, a setup page confirms the installation and says what happens next, instead of the home page. The new chart value `config.workspaceCreationPolicy` sets the policy.

  **Operators:** Under the default `ADMIN_ONLY` creation policy, a new GitHub App installation by another account now waits for an instance admin to approve it in the instance admin console. Existing workspaces are unaffected. To keep App installations creating workspaces without approval, set `config.workspaceCreationPolicy: SELF_SERVICE` (it also opens `POST /workspaces` to every signed-in user).

- You can now comment `/hephaestus review` on a GitHub pull request to ask for a review, as on a GitLab merge request. The same checks apply as for **Request review**. Hephaestus answers with a comment on the pull request when no feedback answers the request.
- GitHub synchronization always uses the buffered update watermark. The first sync still uses the configured timeframe, and historical backfill still reads older work.

  **Operators:** Remove `HEPHAESTUS_SYNC_INCREMENTAL_ENABLED` and `hephaestus.integration.github.sync.incremental-sync-enabled` from your configuration.

- The one-host installation requests a ten-year lifetime for the internal PostgreSQL server certificate, matching its CA.

  **Operators:** After applying the updated platform certificate manifest, wait for cert-manager to issue the replacement certificate. Restart PostgreSQL to load it, as the TLS certificate procedure describes.

- Deleting your account and deleting a workspace now ask for a recent sign-in. If your sign-in is older than the configured window, Hephaestus asks you to sign in again and deletes nothing. The audit log records a refused workspace deletion as **Workspace deletion**, and a refused account deletion under **Account deleted** as a failure.
- Issue discussions with an unknown comment count no longer count as complete evidence. Existing zero issue comment counts show as unknown until the next backfill. Positive counts and pull request counts keep their values.

  **Workspace administrators:** after the upgrade, select **Run backfill** on each GitHub or GitLab connection in the integration settings. Until then, the issue comment counts that were zero show as unknown. After the backfill, request a new review for work whose evidence was incomplete.

  **Operators:** Stop every runtime role before this upgrade and take a verified database backup. Run the migration, then start only the upgraded roles. The previous server cannot read unknown comment counts. Restore that backup before rolling back the server.

- The server now connects to PostgreSQL as `hephaestus_app`, a role that only reads and writes rows. Only the migration Job connects as `hephaestus_owner`, the owner of the schema. Neither role is a superuser or creates roles, and row-level security applies to the application role, so a compromised process or an injected query can no longer administer the database server. PostgreSQL receives only the SCRAM verifiers of the database passwords, never the passwords, and not even the verifiers reach the statement statistics or the server log. The setup also works with the administrator of a managed PostgreSQL service. No Hephaestus process logs in as the PostgreSQL administrator.

  **Operators:** the release Secret replaces `DATABASE_USERNAME` and `DATABASE_PASSWORD` with `DATABASE_OWNER_PASSWORD`, `DATABASE_APP_PASSWORD` and, for the bundled PostgreSQL, `DATABASE_ADMIN_USERNAME` and `DATABASE_ADMIN_PASSWORD`. With an external PostgreSQL, set up the two roles with the chart's `files/database-roles.sql` first. `helm upgrade` stops while a key is missing or the Secret still holds an old one. See the migration guide.

- Outbox attempts carry their action ID, kind, attempt count, and workspace where applicable on every log record, including records from provider adapters.

  **Operators:** Update searches for `context.installation_id` to `context.installation.id` and `context.proxy.apiProtocol` to `context.proxy.api_protocol`.

- Log records name their trace in the Elastic Common Schema fields `trace.id` and `span.id`, so a log store or a collector's trace parser links each record to its trace without a custom mapping. A local development server writes readable text to its console. Every deployed role still writes JSON.

  **Operators:** Search, parse and alert on `trace.id` and `span.id` instead of `context.traceId` and `context.spanId`.

- You can now install Hephaestus on a managed Kubernetes cluster on which you are not a cluster-admin. The new `cluster.yaml` profile runs reviews on the cluster's default runtime with user namespaces and runs the agent-sandbox controller in the release namespace. With it, the chart creates no cluster-scoped object. The release's k3s bundle now carries an admin bundle for the cluster's admins: the agent-sandbox definitions, the three PriorityClasses and one read-only ClusterRole for the controller. A preflight checks your access, the admin bundle, the namespaces, the Gateway and the storage before you install, and gives one line per missing item that you can forward to the admins. The admin guide's new page, "Install on a managed cluster without cluster-admin", gives the steps. The sandbox isolation gate takes the cluster's DNS Service with `--dns`, for distributions such as RKE2.
- Links in Hephaestus's answers and in feedback text now open only when they point to Hephaestus or to a service that your workspace connects, such as GitHub, GitLab, Slack or Outline. Any other address shows as text, in the web app and in Slack, so a link that a repository or document planted cannot carry your context to another site. Slack mentions such as `@here` in an answer show as text too. Practice guides keep their links.
- One-host installers refuse release changes and failed or pending releases instead of starting an unsafe migration.
  **Operators:** Use the stopped schema-upgrade procedure for a release change: stop every role, verify a matching restore point, migrate, then start the new roles.
  Restore that backup before returning to the old release after a migration failure or refusal.
- Single-node installs use the `small` profile on both 16 GiB and 32 GiB hosts.

  **Operators:** Remove `small-16gib` from `HEPHAESTUS_CHART_PROFILE` and remove the `profiles/small-16gib.yaml` values argument before upgrading. Keep `small`.

- You can now see whether the outbox keeps up. New gauges count the actions that have not ended (`action_backlog`), and show how long the oldest due action of each kind has waited (`action_oldest_due_seconds`). `HephaestusOutboxStalled` fires when an action has been due for more than 15 minutes, and `HephaestusOutboxUncertain` fires when an action ends uncertain, such as an email whose sending cannot be confirmed. The runbook has a row for each.
- Model calls now wait for a model in bands, with a fair share for each workspace. A conversation's calls go first. A requested or event review's calls and every composition come next, and scheduled and backfill reviews' calls come last. Within a band, the workspace with the fewest calls in flight goes first, and then the review with the fewest. Calls in flight of every band count toward a workspace's share. A scheduled or backfill review's call that waits 30 seconds moves up one band, so it no longer waits behind a steady stream of other reviews' calls.

  **Operators:** the model call metrics `llm_pool_permits_active`, `llm_pool_permit_wait_seconds`, `llm_pool_permit_abandoned_total`, `llm_pool_permits_granted_total`, `gen_ai_client_operation_time_to_first_chunk_seconds`, `gen_ai_client_operation_duration_seconds`, `gen_ai_client_calls_total` and `gen_ai_client_tokens_total` replace the `class` label with `band`, which is `interactive`, `batch` or `background`. `llm_pool_waiters` replaces the `queue` label with `band`. The bundled alerts and dashboards read the new label. Change your own queries that read `class` or `queue`. `hephaestus.agent.capacity.permit-aging` sets how long a call waits before it moves up one band.

- The one-host installer adds more host names to the Gateway with `--extra-host NAME`, for an alias or a redirect from an old host name. Each name gets its own HTTPS listener and a `Let's Encrypt` certificate, and the redirect from HTTP to HTTPS covers it. Attach your own route to the listener of the name. `--render-platform` prints the platform file that a run would install.
- On the one-host k3s platform, the agent sandbox templates now use gVisor, which puts a kernel of its own between a sandbox's code and the host. The installer downloads the pinned gVisor release, checks it, and installs it with the platform.

  **Operators:** the host must reach `storage.googleapis.com` during the installer run, and the first run with gVisor restarts k3s once.

- The one-host installer sets the node address and the node name of k3s with `--node-ip` and `--node-name`. It writes them to `/etc/rancher/k3s/config.yaml.d/50-node.yaml`, so `/etc/rancher/k3s/config.yaml` stays the shipped file. `--check-platform` shows the keys of that file, reports any other key in it, and reports each other file in `config.yaml.d/`.

  The installer replaces `config.yaml` with the shipped file on each run, as before. If you added `node-ip` or `node-name` to it yourself, give them with these options. The installer stops when a run would rename the running node, or when `--node-ip` names an address that the host does not have.

- The one-host installer can install the platform alone. `k3s-install.sh --platform-only` installs the pinned k3s and the platform files, and no release, for a host where pull-based deployment applies the chart. `k3s-install.sh --check-platform` changes nothing: it names each installed platform file that differs from the files beside the installer, and it stops with an error when one differs.
- New practice identifiers cannot use names reserved for practice API routes. The practice editor and both create APIs use the same validation rule. Group identifiers keep their format, and existing identifiers are not renamed.

  **Operators:** Check existing workspace and catalog practices for reserved identifiers before upgrading. Resolve any collision before the upgrade. The migration guide lists the preflight query. Practice identifiers remain immutable.

- CSRF denials use RFC 9457 problem responses in both workspace address modes. The generated API contract declares the problem media type and keeps extension fields, such as validation errors and request references, at the top level.

  **Operators:** Update custom API clients to read `application/problem+json` responses and their top-level fields. CSRF denials use the `csrf-token-rejected` problem type. The migration guide gives the client steps.

- Product feedback drafts use the server's model gateway, with shared capacity and egress checks. A busy model delays a draft without spending a retry. Each provider call records its frozen price and usage in the instance ledger. Drafts have up to three failed-call attempts. Queued drafts expire after ten minutes. Recovery of an in-flight claim can take longer.

  **Operators:** Keep a verified pre-upgrade database backup for recovery. If your firewall limits server egress, allow the provider of the instance model selected for product feedback. Drafts need the agent runtime enabled on the server.

- **Members** now shows whether each workspace role comes from GitHub or GitLab, or was set in Hephaestus. A role that an admin changes in Hephaestus now stays when GitHub or GitLab syncs again. **Use GitHub role** or **Use GitLab role** lets the provider set it again at the next sync.

  Concurrent provider syncs and manual role changes keep the role set in Hephaestus and record each role change once.

- Webhook deliveries now wait in PostgreSQL instead of NATS JetStream. The server stores each verified delivery for every workspace that monitors its repository, channel or connection before it answers the provider, so a repository that a workspace starts to monitor misses no event. A delivery that a provider sends again is stored once. Dead letters keep their payload: a replay works for 30 days after the failure. Erasing a person also deletes the deliveries that name them, including GitLab push deliveries that carry their provider ID. Erasure includes deliveries being processed and blocks late handler writes from restoring their content. It removes inbox data before the final conversation copy scrub, including when a failed erasure resumes. Erasure keeps deliveries from other source servers separate. Invalid UTF-8 deliveries are rejected before storage.

  **Operators:** drain the webhook streams before you upgrade, and replay the dead letters that you want to keep: the upgrade does not carry them over. The chart refuses `webhook`, whose last setting `webhook.stream` is gone, and `config.consumerInactiveThreshold`. The stream alerts are gone; `HephaestusProviderEventsWaiting` and `HephaestusProviderEventBacklogUnsampled` watch the inbox, and `integration_consumer_retry_total` replaces `integration_consumer_nak_total`.

- Provider events of a workspace stay in order when an event takes longer than the handling lease, and a webhook replay no longer runs at the same time as a live event of the same workspace. A replay that finds another event of the same stream still in progress or waiting for its retry, or another replay of that stream, now returns HTTP 503, so you can try again.

  **Operators:** The broker is removed. Follow the complete removal list in **Remove the retired sync broker values before upgrading** instead of the previous external broker version instructions.

- A public activity page no longer names contributors who have no account that chose to show. It counts them instead, as "and N more contributors". A workspace administrator can name them with **Show contributors without an account** in the public activity page settings, and turn it off again.

  Turning that choice on asks for confirmation before it publishes names. Turning it off takes effect at once.

  The public activity page also no longer sends the logins of the people who helped most, which no page showed. In instance administration, the product feedback entry is now called Reports.

  Public activity settings save only the choice you change, so one save cannot restore names that another save hid.

  **Operators:** After the upgrade, published public activity pages stop naming contributors without an account. To keep naming them, a workspace administrator turns on **Show contributors without an account**. API clients that call `PATCH /workspaces/{workspaceSlug}/public-activity` can omit the settings that they do not change. Follow the migration instructions before upgrading.

- Models for practice scripts are gone, because a practice script now makes no direct model call. **AI models** no longer offers decision, embedding or reranking assignments, and a connection can no longer use the Decisions, Embeddings or Rerank API. **AI usage** no longer has the table of these models by practice, and a review's **Practice scripts** section no longer has the **Script models** and **Script calls** columns. Past usage of these models stays in **By use** and **By day**.

  **Operators:** The upgrade deletes the decision, embedding and reranking assignments, and the instance connections that use the Decisions, Embeddings or Rerank API, with their models. `PRACTICE_REVIEW_DIRECT_MODEL_TOKENS_PER_ATTEMPT`, `PRACTICE_REVIEW_DIRECT_MODEL_SEARCH_UNITS_PER_ATTEMPT` and the `llm.proxy.practice_script.unattributed` metric are gone. Remove the two variables from your configuration if you set them. Without the 4 direct script calls, an attempt has at most 170 model calls in flight, and the default of `SANDBOX_API_REQUESTS_PER_MINUTE` falls from 696 to 680. Stop every role for this upgrade; follow the migration guide.

- Hephaestus no longer needs a NATS broker. Live sync hints travel between server replicas through PostgreSQL; the app still reads sync state through REST and polls if a hint is missed.

  **Operators:** Remove the retired broker values and image entry from every values file before upgrading, as the migration note lists. Remove broker environment settings and unused credentials. The chart refuses retired keys and no longer creates broker objects. The PostgreSQL budget includes the sync notification listener during rolling updates.

  With the existing template requests, removing the broker lets the small profile admit eleven automatic turns without backups and seven with backups, alongside five reviews. The requests remain unmeasured template values; qualification owns workload right-sizing.

- The API no longer serves reads that no Hephaestus client uses: `GET /workspaces/{workspaceSlug}/practices/feedback/resolution-counts`, `GET /workspaces/{workspaceSlug}/connections/{id}/audit` and `GET /product-feedback/{feedbackId}`. A review's detail no longer carries `stageTiming` (its jobs carry the same times), a connection no longer carries `instanceKey`, `stateReason` or `capabilities`, and Slack preferences no longer carry `slackUserId` or `slackDisplayName`. **API clients:** read a report through `GET /product-feedback/mine`, and a review's timing from `runtime.jobs`.
- Practice reviews always have Git checkout enabled on the server and worker.

  **Operators:** Remove `config.gitCheckoutEnabled` from chart values and retained `site.yaml` files before you upgrade. The chart refuses this retired key.

- Workers no longer run practice reviews themselves. Every review runs in its own agent sandbox, so the worker's review Job runtime is removed.

  **Operators:** remove `AGENT_POLL_INTERVAL` and `AGENT_CLAIM_BATCH_SIZE` from your configuration. They have no effect. These metrics are no longer exported: `sandbox_containers_active`, `sandbox_executions_total`, `sandbox_execution_duration_seconds`, `sandbox_start_failures_total`, `sandbox_review_starved_seconds`, `sandbox_cleanup_failures_total`, `sandbox_reconciler_*`, `worker_capacity_*`, `worker_drain_active`, `agent_job_drained_total` and `agent_job_execution_duration_seconds`. Remove dashboards and alerts of your own that read them.

- A review's commands and custom practice programs now run in their own containers, without its credential and with no way to reach the network. Only the review's own process holds the credential, and it can no longer start a process. A repository search shows that something is absent only when Hephaestus has confirmed it, so a result that rests on a search it could not confirm is withheld.

  **Operators:** rebuild custom agent images from this release to match the official image's runtime contract.

- Each practice review now runs in an agent sandbox of its own. When a review is due, the server starts the review's sandbox. The sandbox measures the review, then composes its feedback in the same sandbox. A review sandbox reaches only the server's gateway, and every model call and result that it sends counts only for the review it runs and only while that run holds its lease.

  Reviews use the agent-sandbox controller and the chart's sandbox templates, which the chart already installs. `SANDBOX_MAX_CONCURRENT` still sets how many review sandboxes run at once. The new alert `HephaestusAgentSandboxDispatchFailing` fires when the server keeps failing to start the sandboxes of due reviews. `HephaestusAgentSandboxUnisolated` fires for a sandbox whose network policy did not hold in time.

- The production server now refuses to start unless its API issuer is a root HTTPS origin.

  **Operators:** Set `hephaestus.auth.issuer` to the public API root origin, for example `https://api.example.test`. Keep an API prefix in `hephaestus.auth.api-base-path`. Changing the issuer rejects existing access tokens, so users must sign in again. Follow the migration instructions before upgrading.

- Sandbox quotas now count each template's resource requests and RuntimeClass overhead. The conversations quota also holds the two sandboxes used by the isolation gate. The one-host gVisor RuntimeClass declares 48 MiB and 10m of overhead. Set `sandbox.templates.podOverhead` to match a custom RuntimeClass. The single-node profile reserves memory for five review sandboxes.
- Scheduled scan runs now end with **Run limit reached** when they use their fixed spending cap.
  They no longer block later scheduled checks in the workspace.
  Existing scheduled checks in a budget pause at their fixed run cap end automatically the next time they are checked.
  In-flight scans must first finish, and their costs must be known.
  Runs with no remaining targets finish even when no budget remains.
  Temporary funding pauses and unknown review costs still pause the run.
- Practice scripts now import from the core, SCM, chat, and docs entries only. The direct-model entry `@hephaestus/practice-scripts/models` is removed. A stored script with any metadata is refused as invalid when you validate or run it. Decision, embedding and reranking assignments do not apply to public scripts. Chat and document record schemas are private; use the `chat` and `docs` helpers to read these records.

  **Operators:** Before upgrading, update custom scripts that import model helpers or record schemas. Keep script `meta` empty, prepare evidence, and call `ctx.review`. Configure the review model and budget in the workspace. Validate the updated scripts before enabling them.

- The server now receives provider webhooks itself, so an installation runs one application Deployment. There is no webhook Deployment to size, update or watch, and its alerts now watch the server: `HephaestusServerDown` and `HephaestusServerUnready` replace `HephaestusWebhookReceiverDown` and `HephaestusWebhookReceiverUnready`. While no server runs, providers cannot deliver: GitHub redelivers the deliveries that failed in the past two hours, Slack retries, and the routine sync repairs GitLab and Outline.

  **Operators:** the chart refuses `webhook.replicas` and `webhook.resources`. Remove them before you upgrade. `webhook.stream` stays. Outside the chart, `HEPHAESTUS_RUNTIME_WEBHOOK_ENABLED` and the `webhook` Spring profile are gone: route `/webhooks` to the server.

  Logs keep the run, claim epoch, subject and review at sandbox boundaries. The retired `runtime.role` field is removed.

- Server updates can keep the API and provider webhook reception available. The chart uses two servers by default and a rolling update; the small profile keeps one steady server and reserves its replacement. Sandboxes retry an interrupted model stream and admit the completed answer once.

  **Operators:** Remove `server.rolloutStrategy` from your site values. Reserve room for the draining servers and their replacements before updating. Use the target release's small profile. Its database pool follows the inbox and sandbox holder caps, and its PostgreSQL connection limit includes both servers and all other clients. Remove copied pool and `postgresql.parameters.max_connections: 80` overrides, or recalculate them against the complete budget. Its automatic conversation capacity includes the replacement server. The stopped cutover to 1.0 still applies.

- The server now runs the practice review and conversation sandboxes itself, so an installation has two roles: the server and the webhook receiver. There is no worker Deployment to size, update or watch. The server's API stays ready while its sandbox isolation probe runs or fails; only the sandboxes wait for the probe.

  **Operators:** the chart refuses the `worker` values. Move them before you upgrade:

  - `worker.enabled` is now `sandbox.enabled`.
  - `worker.sandbox.namespace`, `worker.sandbox.reviewMemory`, `worker.sandbox.quota` and `worker.sandbox.templates` are now `sandbox.namespace`, `sandbox.reviewMemory`, `sandbox.quota` and `sandbox.templates`.
  - `worker.runtime` is now `sandbox.runtime`, with the same keys.
  - `worker.sandboxGateway.maxConnections` is now `sandbox.gateway.maxConnections`.
  - `networkPolicy.workerGatewayPorts` is now `networkPolicy.modelGatewayPorts`.
  - `worker.replicas`, `worker.rolloutStrategy`, `worker.drainTimeoutSeconds`, `worker.databasePool`, `worker.gitCache` and `worker.resources` are gone. Set `server.rolloutStrategy`, `server.drainTimeoutSeconds`, `server.databasePool`, `server.gitCache` and `server.resources` instead. The server's defaults now hold its sandboxes' reviews: a pool of 48 connections, 3 GiB of memory and a 70 GiB git cache.
  - Outside the chart, `HEPHAESTUS_RUNTIME_WORKER_ENABLED` and the `worker` Spring profile are gone. Set `AGENT_ENABLED=true` on the server to run sandboxes.

  The server keeps one replica and uses `Recreate`, so two server versions do not process provider events at once. It waits for in-flight review runs for up to 30 minutes, or 10 minutes in the small profile, before it closes the gateway. The Pod grace and Helm timeout cover that window and shutdown.

  A server with agent jobs enabled now refuses startup without `HEPHAESTUS_CONVERSATION_LOOP_SECRET`. Outside the chart, replace `HEPHAESTUS_WORKER_DRAIN_TIMEOUT` with `HEPHAESTUS_AGENT_DRAIN_TIMEOUT`.

- Signing out other sessions, one at a time or all together, now asks you to confirm access when your last sign-in is not recent. You can still sign out the current session through the account menu. The admin guide now says how many sessions an account can hold and how an operator ends every session on the instance.
- Slack workspace connections no longer need a separately configured redirect address. Hephaestus derives the OAuth callback from the API address, and uses the same callback to authorize and to exchange the code.

  **Operators:** Remove `config.slack.redirectUri`, `HEPHAESTUS_INTEGRATION_SLACK_REDIRECT_URI` and `hephaestus.integration.slack.redirect-uri`. Register the canonical callback, normally `https://<host>/api/oauth/callback/slack`, on the Slack app before upgrading. The chart refuses the retired key.

- Heph posts its complete answer in Slack. Direct messages and thread replies arrive as one message. The app keeps showing the answer as Hephaestus writes it. You can stop an unfinished answer in the app.

  **Operators:** Stop all server replicas and keep a verified pre-upgrade database backup before upgrading. The migration removes the old Slack delivery and stream fields. Replies already in flight during the cutover can remain unconfirmed; their full answers remain in the app.

- Scheduled repository sync settings now use `config.sync` in the chart. The schedule, lookback, startup behavior, and cooldown keep their values. The server's explicit sync and backfill environment names now start with `SYNC_`.

  **Operators:** Before upgrading, move the site-file group `config.monitoring` to `config.sync`. Keep its four child settings. Replace any explicit `MONITORING_*` sync or backfill variables with the names in the migration guide. The old chart group and environment bindings are removed.

- Team API routes now use `/teams`. Send visibility updates with PATCH and a required `{ "hidden": true }` or `{ "hidden": false }` JSON body. Query-only and primitive boolean requests are no longer accepted.

  Add a team label with PUT and remove it with DELETE at `/api/workspaces/{workspaceSlug}/teams/{teamId}/labels/{labelId}`. The repository and label-name POST route is removed.

  **Operators:** Before upgrading, update API callers to use these routes and request bodies.

- A stopped conversation answer keeps what Hephaestus wrote before the stop. Questions run in their conversation's order, including after two accounts are linked.

  **Operators:** stop every role before you upgrade; see the migration guide. `hephaestus.mentor.turn.capacity` is now `hephaestus.agent.capacity.turns`, and the turn lease is `hephaestus.agent.capacity.turn-lease-ttl`. The chart's `conversationLoop.turns` and the `HEPHAESTUS_MENTOR_TURN_CAPACITY` variable are unchanged. `hephaestus.mentor.turn.lease`, `hephaestus.mentor.turn.lease-reaper-delay` and the metric `mentor_turn_lease_reaper_failure_total` are gone: the run reaper's `agent_run_reaper_failure_total` covers turns. The `worker_registry` table, the `hephaestus.agent.heartbeat-interval` setting, the metric `worker_liveness_heartbeat_failures_total` and the review queue's `activeWorkers` field are gone: an agent run's lease shows whether its worker lives.

- An exemption on a whole class of code no longer turns off the server's check that a database statement stays inside one workspace. Only an exemption on one method does. A statement that the check refuses is counted in `tenancy_violation_total` and logged as `Tenancy violation (throw)`. The new alert `HephaestusTenancyViolations` fires on it. Load the rule file of the release to get it. The `tenancy_bypassed_violation_total` metric is removed. It counted what the class-wide exemptions let through. Its bundled dashboard panel is removed, and your own panel that reads it shows no data now.
- Concurrent requests can no longer create two monitors with the same repository name in one workspace. A conflicting request returns a conflict response.

  **Operators:** Stop every role before upgrading. The upgrade stops if duplicate monitor names exist. Reconcile those monitors against the provider’s repository IDs before retrying. It does not remove or merge your monitors.

- Each model call of a review or a conversation answer now has its own usage row, written when the call starts and measured when it ends. Spend counts toward a budget as soon as a call ends, not when its review or answer ends.

  Every model call now has an output limit, so each call has a most it can cost: its upper bound. A call counts toward a budget at its upper bound while it runs. A call whose usage Hephaestus cannot measure, such as a call without a usage block, a call cut off before its answer, or a call still open when its worker stopped, is now recorded without a cost and keeps counting at its upper bound. Before, some of these calls left no record, and others paused a capped budget for the rest of the month. **AI usage** shows the upper bound apart from the confirmed spend, as "Up to $X more from N calls whose usage was not measured", and a review's cost that includes one reads "Up to".

  **Operators:** stop every role before you upgrade; see the migration guide. A chat model needs an output limit: the proxy refuses a call to a chat model without one with status 400. It clamps the output limit of each chat request to the model's limit, and writes the limit into a request that names none. Multiple completion choices count toward the call's upper bound. The proxy accepts text inputs and client-run tools; it refuses images, audio, files and provider-stored inputs because their token counts cannot be bounded by the request size. An OpenAI-compatible server that ignores the output-limit field can write past a call's upper bound. A capped purse now starts a call only while the call's upper bound fits in what is left of the cap, and refuses it otherwise as a reached cap. The `llm.budget.exhausted` counter counts measured spend only. A call of a model without a price has no upper bound and still pauses a capped purse. The new column `llm_usage_event.cost_bound_usd` holds each call's upper bound. The `review_job_attempt_usage`, `review_job_attempt_charge`, `review_job_script_usage` and `mentor_turn_attempt_usage` tables and the usage columns of `review_job` and `mentor_turn` are gone: `llm_usage_event` holds each call. The repricing pass now prices unpriced usage of every month, oldest first, not only of the current month. The metrics `llm_proxy_usage_late_settled_total`, `llm_proxy_usage_accumulate_superseded_total`, `llm_proxy_usage_mentor_failure_total` and `llm_proxy_usage_mentor_superseded_total` are gone. `llm_proxy_usage_accumulate_failure_total` now counts a call whose measurement could not be written, and `llm_usage_unverifiable_total` also counts the open calls that the end of a run settles.

- A signed-in person who is not a member of a workspace now gets the same "not found" answer as for a workspace that does not exist, so nobody can find out which workspaces exist on an instance. Members who lack the role for an action still see that they need more access.
- Making someone a workspace owner, or taking the owner role from another owner, now asks for a recent sign-in, as instance admin role changes already do. If your sign-in is older than the configured window, Hephaestus asks you to sign in again and leaves the role unchanged. Taking the owner role from another owner now also asks you to confirm first. Changes between member and admin, and lowering your own role, stay one step. The audit log records a refused change as **Workspace owner change**.

### Patch Changes

- An account whose deletion has started can no longer be unblocked, claimed or reactivated by any path. The database refuses it too.
- New local databases get a random password and a Compose project name for their checkout. If your checkout already has database files, set its actual `POSTGRES_PASSWORD` and `COMPOSE_PROJECT_NAME` before you run local database commands. Commands no longer assume the password `root` or the shared project name `server`. To discard local data, set both values explicitly, then run `vp run dev:reset`. Kubernetes installations are not affected.
- Provider-event failure logs identify the operation and inbox event, and retain the application call site when framework frames fill the trace limit. When the driver supplies a valid SQLSTATE, it appears without exception messages or payloads.
- Feedback that a review composes comes only from the review's composer and its model. The server relays a composer's model request only when the request continues that composition's conversation in the order that the composer uses, with no text that the server or the model did not write. It runs a composer tool call only when that model wrote it, and only once. It refuses any other request with the reason `NOT_COMPOSER_REQUEST`, which the model proxy's refusal metric counts.
- Links from the web app to the documentation of a release open the docs of the latest release. A build that is not a release, such as a local build, opens the docs of the next release.
- Log records about GitHub organizations, the project's contributor list and development sign-ins name IDs instead of logins.
- A review that says the repository lacks something now needs a search for that thing. A search for anything else no longer backs the claim, and such a result is withheld as `absence_not_searched`. When that search found matches, the result must also say what they are, and practice pages show this.

  A Does not apply result must also account for search matches. Generic test labels and a different inflection of a search term cannot justify an absence claim.

- Account settings now show an error when an export download fails. No file is saved for a failed request, and you can try the download again.
- The admin guide's Kubernetes and Observability pages are now split into focused pages. Kubernetes becomes these pages:

  - Install on a Kubernetes cluster
  - Install on one host
  - Helm chart reference
  - Sandboxes
  - Use an external PostgreSQL
  - Connect to services on a private network
  - Maintain nodes and the database

  Observability becomes Set up monitoring, Alert rules, Metrics and Log records. The backup and restore commands are now on Backup & Restore. The upgrade procedures are on Upgrade. The chart's install notes and the one-host installer link to the new pages.

- A review that reads the earlier feedback on its pull request or issue now holds one database connection instead of two, so many reviews composing at once no longer risk exhausting the connection pool. Feedback that another review delivers during that read still stops the new feedback as Public history changed.
- Model calls that the instance admitted no longer fail as provider errors when more than 100 calls to one provider run at once.
- The Pod that keeps the agent image on each sandbox node is no longer at risk of an out-of-memory stop. On a gVisor node it used 15 MiB against its 16 MiB limit (staging bench, 2026-11-10), and a stop lets the node remove the image. It now requests 16 MiB with a limit of 32 MiB.
- A server with agent jobs off can start without Kubernetes Pod metadata under the E2E profile. The profile now honors `AGENT_ENABLED=false`, including during the seeded release upgrade.
- The server can now request and delete agent-sandbox claims in the sandbox namespace, and it deletes each claim that no work needs. The chart grants this in the server's Role in the sandbox namespace and gives the server the names of the sandbox warm pools and the gateway address. No operator action is needed. A new alert, `HephaestusAgentSandboxReaperFailing`, fires when the server keeps failing to delete such claims.
- The API reference and generated clients now show the status codes the server returns. This covers catalog creation, data exports, sessions, account deletion, login providers, and monitored repositories.
- When a practice review cannot run because its author is a bot, admins now see “Hephaestus does not review work by bots.” Unknown authors and other unavailable roles keep their own explanation.
- Model calls of one workspace that start at the same moment no longer stall the server while it checks the workspace's model budget. Before, such calls could hold every request thread, so that other requests waited until they failed with a database connection timeout.
- Reading a repository's files and getting a GitHub installation token no longer hold up the server's other work while they wait on Git or on GitHub. Before, concurrent requests for the same repository version or installation could hold every request thread until they finished.
- A call pool now reads the rate limit headers of Anthropic and OpenAI and pauses briefly when a provider's bucket is empty, so an empty bucket no longer lowers the limit of calls in flight. An instance admin can set `inputTokensPerMinute` and `outputTokensPerMinute` for a provider with separate token buckets. The tokens that a provider reports now replace `tokensPerCall` when a call ends, so a conservative bound no longer holds back calls for a full minute. Anthropic's spend limit now reaches the caller at once instead of waiting.
- The pull-based reconciler now treats the step from a release candidate to its stable release, such as `1.0.0-rc.6` to `1.0.0`, as a stopped cutover. Before, a host that ran a candidate applied 1.0.0 as a rolling upgrade, though [Upgrade to 1.0](/admin/upgrade-to-1-0) requires every role to stop.
- A review that needs more than one attempt now finishes. Before this fix, a retry whose remaining practices read only the code, such as the diff and the repository tree, could not prepare: it captured no record of the pull request or issue, so every later attempt failed and the review stayed open. Each capture now always reads the work's record, whatever its practices declare.
- The configuration reference now shows the unit and the parser of each chart resource size, time interval, retention and raw byte limit, beside its schema bounds.
- Scrubbing the GitHub issue of an erased product feedback report now goes through the same outbox as filing. Each scrub retries with the outbox's backoff and still becomes a manual step for an admin when it has not finished after 30 days. A scrub whose answer from GitHub was lost first looks for an issue it may already have moved, and repeats only the redaction and the close, which are safe to repeat. A step that GitHub refuses goes to an admin at once.
- Workspace notices clear the previous workspace name when no workspace is available to open.
- Feedback composition no longer fails on its first model call after a review is sealed. Each composition receives its configured work window after any retry delay. Model calls and provider readback share the same deadline.

  Provider readback preserves explicit editor facts, so feedback that no one edited remains available for checked correction.

- Connecting GitHub or Slack to a workspace now finishes only in the browser that started it. If the provider sends you back to Hephaestus in another browser, Hephaestus connects nothing and asks you to start again from Hephaestus in that browser.
- Counts use consistent English thousands separators across activity, review, and administration pages. Date labels keep their English day-first format regardless of browser language.
- Hephaestus handles conversation notifications once after a pause and resume.
- When the commit link correction job is enabled, commit Activity now follows corrected provider identities, including a provider answer with no account. The source link and Activity update commit together, so a failed correction can retry without leaving different actors.
- The role setup no longer passes the database passwords on to `psql`: `psql` receives only their SCRAM verifiers, also when you run `files/database-roles.sh` or `files/database-monitor.sh` for an external PostgreSQL.
- The undocumented `hephaestus.practices.seed-default-catalog` setting is gone: the default practice catalog always installs, as it did unless you turned it off. A leftover `HEPHAESTUS_PRACTICES_SEED_DEFAULT_CATALOG` has no effect. Server code that nothing called is gone too; nothing else changes.
- Reviews no longer treat unread GitHub or GitLab discussions as proof that no one commented. Practices that need a whole discussion are withheld with a capture reason instead of recording Does not apply. This includes new work received through a webhook before its first whole discussion sync. For work without a recorded whole read, select **Run backfill** on its integration, then request a new review after the read completes. A withheld review does not restart automatically.
- The chart has no sandbox template for product feedback drafts, because a draft is one model call in the server. No release shipped that template or its value `worker.sandbox.templates.action`, so an upgrade from a release needs no action.
- Temporary recording failures no longer silently drop GitHub or GitLab activity.
  The existing retry job retries failed records every five minutes. A large backlog can take longer to clear.
  If a workspace stops monitoring the source repository or its provider connection is not active, its queued activity ends without a new record.

  Before upgrading, let running person-erasure requests finish. This update adds queued activity to their store inventory.

- The usage ledger retains each failed model call across server replicas.
  The usage ledger records only the failure kind and HTTP status.
  Late usage reports and price changes keep the first recorded failure.
- Passkey changes and verifications now commit with their audit records. If an audit record cannot be written, the passkey operation rolls back. A server stop after commit no longer loses the record. Practice feedback preparation can also resume after a server stop when the provider readback already completed. Repeated recovery does not resume it twice.
- One-click unsubscribe links in emails now include the public API prefix, so mail clients can unsubscribe without opening the web app.
- Erasing a person now also removes their login from a purged workspace that was installed on their personal account. Its slug, login and connection names become `erased-<id>` and its name becomes `Erased workspace`. Only a keyed hash of the old slug remains, so nobody can take that slug. While such a workspace is still active, it keeps the login; purge it first if the person asks for the login to go.
- Reviews that a push or another pull request event starts now give feedback again. Before this fix, every practice of such a review was withheld with "The sources changed before this practice started", and no review reached the model. The cause was the check that runs before a practice starts: it compared the pull request as the event recorded it with the pull request after the next sync. That sync adds the merge state and the checks of the new commit, also when the repository runs no CI, so unchanged work looked changed on GitHub and GitLab. The check now reads the same record that the review read. Feedback from these reviews also stays current when the next sync runs. A new commit, a new comment or other real changes still withhold the practice with that reason. The labels of linked issues are now always read in the same order. Because of this, feedback that read a linked issue with several labels can show as outdated once after the upgrade.
- Temporary Git snapshots now keep their workspace and cleanup owner in the evidence home. Failed removal stays visible to reconciliation and keeps capture admission until the files are gone. Review gateway archives use the review attempt's existing receipt and folder lease.

  Server startup removes abandoned spool copies before accepting new work. If cleanup fails, startup stops; restore the evidence volume's access and free space, then restart. A restart no longer leaves these copies for the attempt-retention grace period. Existing evidence cleanup alerts also report failed spool removal. No new storage service or database table is required.

- A slow model no longer decides where a product feedback report goes. A draft call now gets 120 seconds and up to three attempts before filing goes on without a draft. An issue filed without a draft now says so, gives a real reason and keeps a readable title.
- Feedback is shown as current only while the sources its review could read remain unchanged. An unavailable source for one result does not affect feedback that relies on other readable sources. Frozen scans retain their reviewed scope. Earlier item results without source fingerprints remain available as unverified history. Practices whose sources change before they start stop with a recorded reason. Requested reviews can keep a result for a newer version of the work when their readable sources match.
- Feedback reads back the text and position shown on your work. When the provider shows a problem, Hephaestus can correct its own comments quietly, with at most three edits for one review. Changed words or link destinations need approval again where approval is required. Hephaestus respects comments that people edit and threads that people resolve, reopen or delete. An uncertain write is read back without posting another comment.
- Practice reviews identify earlier posted feedback from delivery receipts. A copied feedback marker in a person's review no longer removes that review from the captured discussion. Text with uncertain authorship stays separate from reviewer advice in the review input.

  Practice reviews focus their summaries on guidance that the line notes do not carry and keep unchanged earlier advice quiet.

  Practice-page feedback and conversation notes can check a recorded explanation against the full verified code it cites.

- Repeated feedback send attempts raise an alert before readback stops retrying. Alerts also report when the server cannot read the attempt count.
- Feedback on the reviewed work now goes out through the same outbox as email and product feedback issues. Each post, correction, readback and withdrawal of a feedback is one action in that feedback's own lane, so the sends of one feedback never overlap and run in order. A send that may have reached GitHub or GitLab looks for its copy by its marker before it writes again. A send that was waiting or in progress during the upgrade runs again after it and reads back first. A manual retry or recheck is a new send with its own attempts, so `practice_feedback_send_attempts` no longer counts the attempts of earlier sends. Operators can watch these sends in the `action.ended` metric with `kind=DELIVER_FEEDBACK`, `EDIT_FEEDBACK` or `RETRACT_FEEDBACK`.
- You can now open **Send feedback** from any page with Cmd+Shift+F on a Mac, or Ctrl+Shift+F elsewhere. The tooltip on the button shows the shortcut. In the dialog, Cmd+Enter or Ctrl+Enter sends from any field, and **Send** shows that shortcut.
- GitHub sign-in and installation checks no longer wait indefinitely for a stalled provider.
  A failed GitHub email lookup still lets you sign in with an unverified email address.
- A local development checkout now creates its PostgreSQL database with a random password instead of the fixed password `root`. The first `vp run dev` writes the password to `server/.env`. A local database that already exists keeps working with its old password until you run `vp run dev:reset`. Kubernetes installations are not affected: the chart always reads the database password from your Secret.
- Each request that an agent sandbox makes to the gateway is now traceable to its sandbox and run. Every log record of the request names the sandbox, its subject and its workspace (`sandbox.name`, `subject.key`, `workspace.id`). A request for one run also names the run and the epoch of its claim (`run.id`, `run.epoch`), but only after the gateway has checked that the run belongs to the sandbox. The request's trace span carries the same attributes.
- GitHub pull requests now retain closing links to issues in the same repository beyond the first 50 references.
  If a GitHub issue or pull request sync reaches its page limit, it keeps its last sync time so the next run can resume.
- A GitHub App installation no longer fails when several workspaces share its account name. An installation on an organization joins only the workspace that already recorded that organization's GitHub identity.
- GitHub sync recognizes native GraphQL error types for its existing retry and missing-resource policies.
  Repository monitors show an unavailable state when GitHub refuses access to the repository, with a scheduled recheck instead of repeated sync errors.
  Unclassified GitHub GraphQL failures include a bounded message in server logs for diagnosis.
- Commit link correction can now ask GitLab for a commit author’s account. Commit capture preserves an existing actor link when it fills in commit details. The correction job remains off by default.
- GitLab issue dependencies now sync for every issue of a project, not only for 200 of them. A sync that could not read some issues' links now reports a warning instead of success.
- GitLab groups with many projects or long project descriptions no longer fail group verification while connecting.
- On GitLab, a `/hephaestus review` comment starts a review only when the comment holds nothing else, as on GitHub and as the user guide says. Before, any text after the command also started one.
- Hephaestus retries removal of suspended GitLab connections' upstream webhooks. This includes hooks whose registration finished after suspension.
- Inbox lease renewals no longer produce false handler-error logs. Routine fence contention is reported as a retry rather than a handler failure.
- Logs from provider event handlers now carry the workspace ID. Installation events have no workspace ID, and dispatch restores the previous log context afterward.
- A slow GitHub API no longer holds a database connection open while Hephaestus checks whether a GitHub App installation is suspended.
- When the first install of the one-host installer fails, its Jobs and Pods now stay for diagnosis, and the installer links to the troubleshooting steps. Before, Helm rolled the install back and removed them. Run the installer again with the same release to retry.
- Commit channels use the image inventory of their target commit, so a change to image names does not require another verifier. A runtime rollback or reconciliation restart keeps newer installed verifier tooling, including a version installed by an operator before an upgrade.
- A sandbox whose call reaches another server moments after the one that started it is no longer refused: an unknown signing key is loaded at once, at most once per second.
- The database now refuses a workspace, erasure request, evidence copy, product feedback report, issue, release check, model call permit or review run in a state that Hephaestus never writes. If an existing row has such a state, the upgrade stops before it changes anything and names the check.
- Routine evidence capture details appear at DEBUG. Encryption failures are logged at the operation boundary. Review lifecycle events remain visible at INFO. Provider setup and workspace diagnostics use IDs instead of account logins and workspace slugs.
- Server logs no longer name people by their GitHub or GitLab login, username or commit email address. They name them by Hephaestus and provider ids instead. On an instance with bootstrap admins, the sign-in of a new account that is not on the list now logs only its provider subject; add `provider:subject` to make it an admin. The data retention guide recommends an age limit for your log store.
- **Make private** on a public product feedback issue now moves the issue through the same outbox as filing. When GitHub's answer to the move is lost, Hephaestus says so, then looks for the moved issue in the private repository and finishes the move, instead of moving it again.
- A model whose **Context window** and **Max output tokens** are not set now gets them from its provider, so new practice reviews and product-feedback drafts on it keep running after the upgrade. Work admitted before its limits were read stays refused; start it again. Hephaestus reads them when you test a saved connection, and when a server starts for each enabled model that has no output limit. It reads Anthropic's and OpenRouter's model listings, vLLM's `max_model_len`, LiteLLM's `/model/info` and the `num_ctx` that Ollama's `/api/show` reports, and ships the published limits of OpenAI's current models. When only the context window is known, or you set only the context window, the output limit is a quarter of it, at most 16,384 tokens. A value that you set always wins and is never overwritten: clear the field to use the provider's value again. The model form shows each value and where it comes from.

  A model that still has no output limit is marked **Limits missing** in **AI providers**, and the `llmModelLimits` component of `/actuator/health` names it. Its calls are refused, as before, until you set **Max output tokens** or **Context window**. A model that had only a context window now runs with a quarter of it as its output limit, at most 16,384 tokens, instead of the whole window; set **Max output tokens** to allow more.

- Waiting model calls can start as soon as another call releases capacity, including calls on another server. Servers make fewer database checks while they wait.
- The `hephaestus.workspace.auto-seed-membership` setting is removed. A server never makes the first person who opens a workspace with no members its admin, whatever profile it runs with. The Helm chart never turned it on, so a chart install needs no action. Operators who set it elsewhere can drop it: the server ignores it.
- Hephaestus no longer comments on a draft pull or merge request. Feedback about a draft goes only to the developer's practice page and conversation. When the work is marked ready, Hephaestus reviews it again, and that review can comment.

  Hephaestus also no longer comments on work that is already merged or closed, unless the workspace turns on **Post feedback after merge**. Before, that setting had no effect and feedback was posted after a merge anyway. The developer's private feedback can still arrive either way, and the timing card counts the feedback that was held back after a merge.

  A reviewer's feedback that is not sent to their conversation now says that the destination gets only feedback about the author's own work, instead of naming public feedback.

- GitHub OAuth secret updates now point to the login-provider rotation procedure.
  When you rotate a sign-in credential, update the existing login provider in Instance administration and mirror it in the Kubernetes Secret.
  Where the provider permits more than one active secret, test a new sign-in before you revoke the old secret.
  A server restart still seeds a missing login provider.
- Disconnecting Outline now also erases the practice results and the feedback that Hephaestus derived from its documents, as a GitHub, GitLab or Slack disconnect already does.
- Operators now get the `HephaestusEventPublicationsOverdue` alert when durable server work, such as an email or an account export, is still incomplete one hour after it started. The `event_publications_overdue` metric names the work that keeps retrying.
- Private practice feedback can name the earlier work that supports a recurring concern.
- A review result can rest an absence only on a source that Hephaestus captured whole. A partly captured source still supports what its cited lines show.
- The one-host k3s platform now installs the agent-sandbox controller, pinned to v1.0.10, beside Traefik and cert-manager. The installer waits until the controller is ready. A later installer run upgrades it when the pin changes.
- The release vulnerability policy now also judges the platform images that the one-host installer installs: k3s and the images it runs, cert-manager, Traefik and the agent-sandbox controller. A fixable HIGH or CRITICAL finding in one of them passes only through a named exception. Each exception records that the pin is the newest upstream release, and it expires after 90 days.

  The one-host platform uses Traefik chart 42.4.0 with the same pinned Traefik v3.7.18 image. Its HTTP and HTTPS entrypoints now continue to accept requests for five seconds after SIGTERM so Kubernetes can remove the Pod from Service endpoints before it stops accepting requests. Pod termination takes five seconds longer.

  The platform proxy has its own policy subject. Its findings no longer share reviewed exceptions with the older Compose proxy.

- The one-host k3s platform now runs k3s v1.37.2+k3s1 and Traefik v3.7.18, which fix known vulnerabilities in the k3s binary, its Helm controller image and Traefik. k3s no longer runs its ServiceLB load balancer or its metrics server, which the platform never used, so `kubectl top` reports no metrics on a one-host install. Traefik keeps the host's ports 80 and 443. The installer of this release upgrades k3s and restarts it once.
- On the one-host k3s platform, Traefik now watches only Gateway API resources. It no longer reads Traefik's own route and middleware resources, which the platform never used, and it no longer has cluster-wide permissions for them. The Kubernetes guide now names the two Gateway route features that a controller must support. It also states that live streams need an idle timeout of at least 60 seconds, not a route timeout.
- The bundled monitoring stack no longer alerts on the lifetime deadlock total first seen after the metrics exporter starts.
  New counter increases still trigger the alert.
- Your Practice profile overview loads faster, most of all when you have a long review history.
- Practices of a review no longer end as "sources changed" when the pull request did not change. A review that started while the discussion sync was still running read the same work later as changed, so every practice was withheld and the review ended partial without a single model call. A practice now starts when the work holds what its capture read, and a real change still withholds it with its reason. Results recorded before this release are not reused for a new review once, because their source fingerprints follow the new rule.
- Two admins who change the product feedback destinations at the same time no longer overwrite each other, and a background refresh of the public repository's issue titles no longer undoes an admin's change such as **Pause**.
- Product feedback reports go to GitHub through the same outbox as email. When GitHub's answer to a new issue is lost, Hephaestus looks for that issue by its marker before it files again, so a report never becomes two issues. A report that a server was filing during the upgrade is looked up first, and filed again only if it is not on GitHub. Operators can watch filing in the `action.ended` metric with `kind=FILE_ISSUE`.
- If the web app cannot load its runtime configuration, it keeps API requests on the current installation instead of contacting localhost. Production builds also keep development tools off by default.
- Hephaestus rejects provider work events before it stores their payload when the connection is not active. Rejections record a reason for GitHub, GitLab, Slack and Outline.
- Provider event handling resumes after a server lifecycle pause without leaving deliveries leased.
- A provider event whose handling hangs no longer holds back the later events of its workspace. After 30 minutes, the event returns to its stream and is retried like a failed event. After the retries, it is stored for replay. A handler that does not stop when it is told to restarts its server, so it never runs beside the next event. The `HephaestusConsumerHandlerTimedOut` alert reports each timeout, and `HEPHAESTUS_INTEGRATION_CONSUMER_HANDLER_TIMEOUT` changes the limit.
- Model tool-choice tests now share model capacity and usage accounting with other AI work. Each synthetic call has a 15-second deadline and a 64-token output limit. Tests respect a paused connection without changing its health record. Disabled models can be tested before activation. Set a price before testing a model in a workspace with a provider spending cap.
- Created-resource and asynchronous status links now use the configured public API origin and prefix. Links stay on the canonical API host when requests come from a workspace host. The API specification advertises the public `/api` prefix.
- Operators and integrators can now see which API operations, browser routes, discovery fields, and posted links stay compatible in 1.x.
- A maintainer's `/publish` on a private product feedback issue now goes out through the same outbox as filing, in order with the report's other GitHub writes. When GitHub's answer to the new public issue is lost, Hephaestus looks for that issue before it creates one again, so a report is never published twice. A pause still holds the command until filing resumes. Resuming a partial publication keeps its existing comment on the private issue.
- A purged workspace stays purged. The database now refuses any change of a purged workspace's status, whatever path writes it.
- The pull-based reconciler applies a change to `/etc/hephaestus/chart.yaml` or to `HEPHAESTUS_CHART_PROFILE` at its next tick. Before, such a change waited for the next promotion, and so did undoing it. The reconciler keeps a digest of these values in `applied.json`. A host that updates its tooling adopts the values that run, without a Helm upgrade.
- Automatic updates remove obsolete release trees even when kubectl has written its discovery cache.
  The current release, rollback release, locked restore points, and local operator files stay on disk.
- Workspace admins can reconnect a disconnected GitLab integration with a new token. Hephaestus verifies access to the same group before it restores sync. Workspaces that used selected projects must select those projects again.
- Release verification applies stricter checks to image build provenance. Each first-party image must match the release source commit and come from a GitHub-hosted build.
- The unused development setting `HEPHAESTUS_DEV_SEED_ENABLED` (`hephaestus.dev.seed-enabled`) and the hidden endpoint that it turned on are gone. No production installation uses them.
- There is no change to behavior. This update removes internal code that nothing used.
  No operator action is required.
- A review whose remaining practices were withheld because the work changed while it ran now ends Partial with the reason "The work changed, so its next review measures what this one did not." Before, it said that it did not record an observation for every practice, or, when the change withheld every practice, that running the review failed. Both pointed operators at the review runtime. A review whose withheld practices all wait for checks now ends with "Something the review needs was not ready." The "Item reviews that end incomplete" alert no longer counts reviews that the work replaced.
- Reviews replaced by a newer update now count in review end metrics and logs.
- Paused reviews of past work and scheduled review runs now continue automatically when their workspace or review model becomes available again.
  They continue from their saved position.
  Runs paused by an administrator still require **Resume**.
- A review's cancel request is now stored in its own database column. An upgrade moves the requests of existing reviews there.
- Large review feedback lists no longer repeat database lookups for each entry. Private text and feedback without readable evidence keep their existing visibility rules.
- Review Pods renew their own attempt leases through the sandbox gateway. Another server can handle renewal during a server replacement. The existing rollout drain stays unchanged.
- Review sandboxes that prepare, compose or hand in results at the same moment no longer hold up the server's other requests. Before, their database work could hold the request threads that other requests needed.
- The review results list reads marks, problem summaries and counts, feedback counts, and developer references in batches. Evidence visibility and result details keep their existing behavior.
- Data retention no longer deletes or empties a review run before its practices get their final results, and a workspace purge waits until every ended review run has them.
- Review lists, details, counts, practice pages and Hephaestus now read the same stored review status. A review waiting for a retry, for room or for its next file shows as queued, and it shows as running only while it runs.
- Reviews wait for a disconnected sandbox gateway to return within their attempt lease and work deadline. A gateway connection failure does not use a model retry. Repeated disconnected responses stop after bounded replays and use the existing infrastructure retry, so an outage cannot keep starting billed calls. Provider failures keep their existing retry behavior.

  Deploy the matching server and agent image; their runtime image contract advances together.

- You can follow one agent run through the server log and its trace. Each record of a review attempt names its run, the epoch of its claim and its subject (`run.id`, `run.epoch`, `subject.key`), and so does the attempt's trace span. When the run reaper takes back a lease, or when an outbox action fails or ends uncertain, the server writes a structured event with a stable `event.name` and the run or action it concerns (`agent.run.requeued`, `agent.run.ended`, `agent.run.reaper.failed`, `action.attempt.failed`, `action.ended.uncertain`). The events name no person and no message content. A log query that matched the message text of these reaper and outbox lines should match their `event.name` now; the observability guide lists the events and their fields.
- Conversation turns can keep their lease through a server restart when a renewal loses its connection. Renewals leave time to reconnect before the lease expires.
- Sandboxes run with a read-only root filesystem. A sandbox writes only to its workspace and to `/tmp`, so no tool in a sandbox can change the files of the agent image.
- A scan review no longer spends past its model budget when two workers serve its model calls: its calls now run one at a time across all workers. If a worker stops during a call, the next call waits up to one minute.
- A repository scan no longer ends with an error when a sync writes the same work at the moment the scan lists it. The scan lists the work again.
- A scheduled scan whose priced spend already reached its budget now ends as out of budget, even when part of its model usage has no price yet. It no longer stays paused until someone cancels it.
- Feedback that says the repository lacks something is sent only when the search behind it read the repository exactly as Hephaestus captured it. If the files changed before the search, the result is held back with its reason.
- The sign-in cookie no longer carries your name or login. Hephaestus reads them from the server when a page needs them, so the cookie holds only what identifies the session.
- After you sign out, the back button no longer shows the page that you left.
- Hephaestus says in Slack that it answers with an AI model: "Hephaestus answers with an AI model and can be wrong." Its first answer in a direct message carries this notice. Its first streamed answer in each thread starts with it. The Home tab carries it too. Later answers in the same conversation do not repeat it.

  The Slack app manifest template now describes Hephaestus as an AI assistant. Operators can show this in Slack: update the app's description and agent description in your Slack app settings.

- Hephaestus's replies in Slack and its weekly digest notes now go out through the same outbox as email and feedback. The server that streams a reply still finishes it. When that server is gone, another server finishes the reply within about two minutes after the turn ends: it posts a reply that nobody started, and it looks for a started one in the Slack history and never posts it twice. The separate Slack reconciler job is gone. Operators find how a reply ended in `mentor_entry.slack_delivery` of its question, a reply in progress in `agent_action` under `slack_reply:<question id>`, and can watch these posts in the `action.ended` metric with `kind=SLACK_POST`.
- When Hephaestus stops receiving events for a workspace, it no longer starts receiving them again from a retry that was waiting when the stop happened.
- A sync that a server restart interrupts no longer shows "Stopping after current step" as if an admin had cancelled it. It shows as running until Hephaestus records it as abandoned by the restart.
- The workspace isolation guard is stricter. A database read or write by a single key now passes without a workspace check only when that key is the row's own identity or the key of a list the row belongs to. For reads without a mapped key, the guard checks every table of a comma-separated join.
- The agent image and the webapp image build with Node.js 24.22.2 and pnpm 12.18.0.
- Hephaestus's answer now appears smoothly while it writes, also when your installation runs more than one worker. Before, its words could arrive in jumps of up to two seconds.
- The web app now connects only to its own address and to the Hephaestus API.
- The server's Role in the sandbox namespace no longer lets it patch or delete a Pod, or read single events. A cancelled or timed-out sandbox now stops when the server deletes its Job, and Kubernetes deletes the Pod first. A compromised server can no longer change the image of a sandbox that runs.
- Workspace details and the workspace selector read connection metadata in fewer database queries. The selector keeps a fixed query count as your workspace list grows.
- The API now lists the real workspace states, `ACTIVE`, `SUSPENDED` and `PURGED`, as the allowed values of a workspace's `status`. It no longer names states that a workspace never has.

## 1.0.0-rc.5

### Minor Changes

- The server now reports how long provider events wait before their first handling, and how long handling takes, per provider. `HephaestusEventsDelayed` fires when more than 10 % of a provider's events keep waiting over five minutes for 15 minutes.
- The server now counts what reviews conclude, what people mark and how developers answer feedback, and `HephaestusResultsMarkedIncorrect` fires when people mark more than 5 % of a week's judged results incorrect. The observability guide adds a query that compares outcomes by practice.
- Repository monitors and stopped GitLab projects now require their provider IDs. A renamed project keeps its selection, and a reused path cannot inherit an earlier stop.

  The first bootstrap of a GitHub PAT workspace now requires GitHub to confirm every repository in its configuration.

  **Operators:** Stop every role before the upgrade. The migration preserves all rows and fills missing IDs from provider identities that the workspace owns on its connection's origin. It names unresolved or duplicate selections and stops before this change writes data. Follow the native provider ID migration entry to repair them or remove an abandoned selection after the required checks.

- A host's reconciler now accepts a later release that adds or removes a chart image, and each release proves that the previous release's verifier accepts it before it publishes.

  **Operators:** a pull-based host with reconciler tooling from before 1.0.0-rc.4 stops at that release with `does not pin the v1.0.0-rc.4 images`. Follow [Hosts with reconciler tooling from before 1.0.0-rc.4](https://docs.hephaestus.build/admin/upgrade-to-1-0#hosts-with-reconciler-tooling-from-before-100-rc4) once, before you resume the timer.

- Product feedback now follows one defined set of states, so a report's status only says what really happened. A report bound for the admins no longer reads **Filing** while it waits, and no status suggests that an email went out. **Operators:** stop every role before this upgrade, because stored states are renamed.
- Sending product feedback now takes one step. Write a sentence and select **Send**: a first report no longer asks you to choose between public and private first. A report stays private unless you select **Post as a public GitHub issue**, and Hephaestus remembers that choice for your next report. The notice after sending says where the report went and how to make it public. Instance admins now get a link to their own private issues in **Your reports**. Each report now carries the page route and release without a step. A route holds no name or ID, and it reaches a public issue only with your choice. The composer no longer sends browser details. **Operators:** add the page route and the release to your privacy notice if it lists what a report carries.
- The sandbox gateway no longer limits a worker to 200 connections that serve a call at once, and it now refuses a flood before it reads a credential. `SANDBOX_API_SOURCE_REQUESTS_PER_MINUTE` limits each connection peer, `worker.sandboxGateway.maxConnections` limits open connections, and the request bodies in flight stay within a quarter of the worker's heap. The defaults fit normal use. The metric `sandbox_gateway_refused_total` with a `reason` label replaces `sandbox_gateway_throttled_total`, so change any dashboard that reads the old name. Two new alerts watch refusals and the connection limit: load the rule file of the release to get them.
- Repositories that outgrow a worker's disk now slow captures before they cost running reviews. Sandbox input archives moved from the fixed 1 GiB `/tmp` to the Git cache volume, and when that volume passes 80 percent of `gitCache.sizeLimit`, the server and worker delete the mirrors they used least recently, except those used in the last 10 minutes. Each deleted mirror costs a full fetch at its next capture. Review checkouts that fill the volume alone can still evict the Pod, so two new alerts watch the volume and evictions: load the rule file of the release to get them.

  **Operators:** `server.gitCache.sizeLimit` and `worker.gitCache.sizeLimit` must now be a whole number of `Mi` or `Gi`. Change a value such as `20G` or `1.5Gi` before you upgrade.

### Patch Changes

- Any worker can now verify a sandbox's credential, which prepares running attempts to outlive the worker that started them. Each worker keeps its signing key in memory and stores only the public key, in a small new table. The upgrade adds that table automatically, and nothing else changes yet.
- Chrome extension packages include the Hephaestus license and third-party license notices for every bundle.
- The upgrade links a GitHub commit's unlinked first author in two cases: a noreply address holds the author's account id, or the email is stored on exactly one user. Every other unlinked contributor stays unlinked. The migration log states how many links it added.
- GitHub repository and team events keep the receiving workspace when several workspaces share an account or monitor the same repository. These events no longer stop ingestion with an ambiguous workspace lookup. Related issues use that workspace only when it also monitors their repository.
- A review whose attempts all ended before they confirmed where its feedback went now closes as Partial with its own reason, instead of Complete. Its results stay. Such a review gets more attempts first, which make no model call, and the new `HephaestusReviewFeedbackUnconfirmed` alert tells operators when one still closes this way.
- A commit with a GitHub noreply address now links through the account id in that address. An address with no account id links only when GitHub names the account.
- The server's workspace check no longer exempts organization memberships or the workspace content eraser as whole classes. Only the two membership deletes that span workspaces stay exempt, each with its reason.
- Practice profile trends use plain labels and show only work counts supplied by the server. Review titles keep the work's link when it has no provider number.
- The server's check that a database read stays inside one workspace now inspects more reads of commits, labels, milestones and repository collaborators. Reads and writes that sync and monitoring need across workspaces are named one by one. A read by the id of a repository or commit still relies, as before, on the code that found it within the workspace.
- The chart now creates the Service `<release>-sandbox-gateway` in front of the workers' sandbox gateways, and the isolation probe proves a sandbox's route through a Service on your network plugin. A worker that cannot prove that route stops at its start, and reports itself not ready later. If the Service name does not resolve, the probe treats the run as inconclusive. Nothing calls the Service yet.
- Active workspaces resume webhook consumption after a local consumer stops or the broker becomes available. A workspace suspension keeps its consumer stopped through transaction completion, and a rolled-back suspension resumes consumption. Fresh consumers start with new deliveries; they do not recover messages from before their creation.
- A single-node upgrade no longer rolls back because a worker was still draining. The `small` profile now drains a worker for at most 10 minutes instead of 30, so the drain, the shutdown and the new worker's start fit in the documented 20-minute Helm timeout. A review that outlasts the drain runs again. It spends no retry, but it counts toward the limit on drains. To keep a longer drain, set `worker.drainTimeoutSeconds` and raise `--timeout` with it.
- The server's check that a database read stays inside one workspace now inspects more reads of teams, team memberships and team repository permissions. The one read that reconciles workspace members from an organization's teams is named on its own. Removing deleted teams after a sync now reads only the teams of that provider.
- Webhook redelivery and administrator replay skip database writes that already committed. A retry continues unfinished writes without repeating completed steps. Delivery keys expire after the longest live or configured stream retention plus one day.
- An open tab can keep working after an upgrade. Values introduced by a newer server show as unknown instead of breaking the page. A quiet update notice offers a reload when you’re ready, without discarding your text automatically.

## 1.0.0-rc.4

### Minor Changes

- New alerts report model calls that wait too long, workers that lose calls in flight, review stages past their bound, containers killed for memory, erasure and retention jobs that fail or stop, and GitHub redelivery runs that read only part of the deliveries. `HephaestusAgentJobsFailing` now notifies after 5 minutes, not at its first evaluation. `llm_pool_permit_wait_seconds` now has fixed bounds up to 30 minutes, so long waits show and a pool exports far fewer series.
- Each shipped alert now carries a `runbook_url` annotation that links the alert response section of the production operations runbook, so a notification can take the reader straight to the response. Load the rule file of the release to get it.
- The chart's monitoring stack now serves five dashboards in the web view of VictoriaMetrics: the overview, reviews and feedback, model calls, database and tenancy, and provider events. Each upgrade brings the dashboards of its release. Open them with a port-forward, as the observability guide describes. The guide also gives the daily reads for tenancy.
- The chart can now run a small monitoring stack beside Hephaestus. Set `observability.stack.enabled` and name a Secret with your `alertmanager.yml` in `observability.stack.alertmanager.configSecret`. VictoriaMetrics then scrapes each role and keeps 30 days of metrics, vmalert evaluates the release's alert rules, and Alertmanager sends the alerts to your receivers. The stack needs `networkPolicy.kubernetesApi`, and it uses no host path and no cluster-wide permission. The new `HephaestusWatchdog` alert fires for as long as the monitoring works: route it to an outside dead-man check. The release now pins and verifies the VictoriaMetrics, vmalert and Alertmanager images.
- The chart can now run postgres_exporter for the release's PostgreSQL: set `postgresql.metrics.enabled`. It shows the statements that take the most database time, by query id and without their text, dead rows by table, and the oldest open transaction. The exporter runs apart from the database, so turning it on or off does not restart PostgreSQL. It reads as `hephaestus_monitor`, a role with `pg_monitor` only. It needs `DATABASE_MONITOR_PASSWORD` in the release Secret, which `hephaestus-keys.sh --metrics` generates. With the bundled PostgreSQL, a Job of each release creates the role. With an external PostgreSQL, the observability page gives the statements to run first. The exporter is off by default.
- The chart can now give your cluster the alert rules of the release that it installs, so the rules change with each upgrade. Set `observability.alertRules.configMap` for a ConfigMap that a Prometheus or a vmalert mounts, or `observability.alertRules.prometheusRule` for a PrometheusRule of the Prometheus Operator. Both are off by default.
  **Operators:** the rule file moved from `deploy/observability/hephaestus-alerts.yml` to `deploy/chart/hephaestus/files/hephaestus-alerts.yml`. If you load the file from the repository, change its path when you upgrade.
- Two new alerts watch conversations. `HephaestusConversationFirstTokenBudgetBurnFast` and `HephaestusConversationFirstTokenBudgetBurnSlow` fire when too many turns start their answer later than 10 seconds, against an objective of 95 % within 10 seconds. `HephaestusConversationTurnsFailing` fires when more than a fifth of an hour's turns fail or lose their worker. Turns that a developer stops do not count. Load the rule file of the release to get them.
- With `postgresql.metrics.enabled`, four new alerts watch PostgreSQL: a deadlock, a transaction that has been open for more than 5 minutes, a table that holds more than 20 % dead rows for an hour, and a transaction ID age of more than 1 billion. The last one is critical, because PostgreSQL stops writes at about 2 billion. The production operations runbook gives the response to each. Without the exporter, the alerts stay silent.
- Operators can now see how long each model call takes, how many tokens it uses and how it ends, for each call pool. `gen_ai_client_operation_duration_seconds` measures a call from its pool's grant to its end. `gen_ai_client_tokens_total` counts input, output and cached tokens. `gen_ai_client_calls_total` counts calls by outcome, including `refused` when a model declines to answer and `length` when an answer hits its limit. `llm_proxy_refused_total` counts the calls that the proxy refuses before they reach a provider, by reason.

  **Operators:** three metrics are gone. `llm_proxy_duration_seconds` is replaced by `gen_ai_client_operation_duration_seconds`. `sandbox_gateway_calls_in_flight_refused_total` is replaced by `llm_proxy_refused_total{refusal="calls_in_flight"}`. `llm_proxy_budget_blocked_total` is replaced by `llm_budget_blocked_total{surface="model_call"}`, which keeps the `cap` label. Change your own alerts and dashboards that read them.

- The bundled PostgreSQL now logs lock waits longer than 1 second, temporary files of 10 MB or more, and autovacuum runs of 1 second or more.

  PostgreSQL error lines no longer quote the SQL statement that failed. The image sets `log_min_error_statement=panic`, because a statement can hold values from a person's work, and the new log lines would quote theirs too. To find slow statements, use the statement statistics. An error line can still quote a value in its `DETAIL`, for example the key of a unique constraint violation. To get the statement back on error lines, set `log_min_error_statement=error` in `postgresql.parameters` or in the Compose `command`.

- When erasure leaves product feedback issues on GitHub for a maintainer, instance admins now get one email per cleanup run that lists every issue, not one email per issue. An issue that needs a retry first is announced in a later email. Hephaestus now refuses to remove the private repository while a public issue can still be made private or still waits to move there. You can replace it with another private repository. **Resolve** in the list of reports not on GitHub now refuses a report that is filed on GitHub, or on its way there.
- When an account or a workspace is erased, Hephaestus now tells instance admins about each product feedback issue on GitHub that it cannot fully remove. After it replaces an issue's text, the edit history still shows the erased text. If its cleanup has not finished after 30 days, a maintainer finishes the cleanup. Each such step sends the admin email and appears under **Needs action** on the **Product feedback** page, with the issue link. Select **Confirm done** after the erased text is gone from GitHub. Hephaestus keeps the issue's location until you confirm, and the audit log records the confirmation. Changes to the product feedback destinations are now recorded in the audit log too.
- A report that is not on GitHub now reaches someone, also on an instance that cannot send email. The main sidebar shows instance admins how many reports wait, and leads straight to them. Once a private repository is set, **File on GitHub** sends a saved report through drafting as a private issue, so reports saved during a gap or **Pause** are no longer stuck. An admin can never publish a report this way. The action asks for a recent sign-in and a confirmation, the composer and the privacy text tell reporters it can happen, and the audit log records who filed it. The list also says when this instance cannot send email. **Keep private** during the hold now files a private issue. Before, it left the report with the admins and said the destination had changed. You can run with no destination and connect GitHub later: the list then offers **Move to GitHub** for everything that waits, and a move can safely run again. Reports sent before this version move as written, and no AI model reads them, because their senders were told only about the admins.
- Logs now hold one event for each queued review job, finished review stage, ended review, settled feedback and ended conversation turn, so one query follows a review from its start to its feedback. These records carry identifiers and stop reasons, never text.
- The worker now measures how long each stage of a review attempt takes: the evidence capture, the sandbox that runs the practice sessions, the wait for a composition slot, and the composition. Read them in `agent_job_stage_duration_seconds` by `stage` and `outcome`, or as `practice_review.<stage>` spans in a trace. The admin guide's observability page also shows how to read the duration of result admission.
- Three new warnings find slow problems that the existing alerts miss. `HephaestusApiErrorBudgetBurnTicket` and `HephaestusApiLatencyBudgetBurnTicket` fire when the API spends its error or latency budget at its full rate for three days. `HephaestusPageExperiencePoorWeekly` fires when fewer than 75 % of page loads in seven days show their content within 2.5 seconds. It needs only 50 loads in a week, so it also works on a small instance.

### Patch Changes

- `HephaestusBackupStale` now also finds the backup CronJobs of a release whose name is longer than 34 characters, whose CronJob names the chart shortens. It finds them by their labels, so add `cronjobs=[app.kubernetes.io/name,app.kubernetes.io/component,app.kubernetes.io/instance]` to the label allowlist of kube-state-metrics. Releases with shorter names need no change.
- A monthly model budget now counts what all running reviews and conversation turns of a workspace have spent, so reviews that run at once no longer each spend the full budget. A running review or turn can now stop at its next model call when the others reach the cap. A cap can still be passed, by the calls already at the provider when it is reached.
- A worker that loses its database now always cancels its model calls before their capacity is given to other calls, and capacity no longer stays taken by a call that outlives its deadline.
- `helm install` and `helm upgrade` now print a warning when the bundled PostgreSQL runs without a backup (`postgresql.backup.enabled: false`). The warning links to the backup instructions. If you back up the PostgreSQL volume yourself, you can ignore it.
- A review that ends early no longer shows a practice as done when nothing measured it. This could happen when a review was cancelled while its retry waited in the queue. The practice now ends withheld, with the reason the review stopped.
- Commits link to a user through the actor a provider resolved for that email, an email stored on exactly one of that provider's users, or a GitHub noreply address on GitHub. Hephaestus no longer matches a commit to a user by an email's local part or a display name, or by the other commits in a merge request, and GitLab sync links contributors only within the repository it syncs. Any other commit stays unlinked. This change clears no existing link, and a later sync can replace one.
- Commit enrichment after a push no longer holds a database connection while it waits for GitHub. A commit whose enrichment cannot be stored is now enriched again on the next sync, instead of keeping its authors without the rest of its details.
- The server's check that a database read stays inside one workspace now inspects the reads that find who contributed to a piece of work under review. Each of them reads by the id of work that review already holds.
- The upgrade clears links between a commit contributor and a user on another kind of provider, such as a GitLab user on a GitHub commit. The migration log states how many links it cleared. A GitLab sync on the previous release can link such a contributor again, for example after you return to that release.
- A repository or project that switched its issues, pull requests or merge requests off no longer gives the nightly reconciliation a warning. Its deletion check still deletes nothing. The reconciliation summary now says how many repositories it skipped for this reason, for example "Checked for deleted items: none found. Skipped 2 repositories with issues or pull requests switched off".
- Person erasure clears copying tool results, later Hephaestus answers and summaries in those conversations, and answers in their child conversations. Open conversations receive the removal, and running replies discard their partial answer and tools before they can retain an older copy.
- The server's check that a database read stays inside one workspace now names, one by one, the reads that must reach every workspace for one person: erasing a person, listing a person's own product feedback reports, and the per-person limits on drafting and filing them.
- Three conditions now have log events that you can query by `event.name`:

  - When GitLab already refused a connection's credential, a server start logs one `integration.credential.refused` warning. Before, it logged an error with a stack trace for a project discovery that could not succeed.
  - A deletion sweep that a repository's disabled issues or pull requests stopped logs one `integration.deletion_sweep.skipped` record at INFO. Before, it logged two warnings. Other reasons for a skipped sweep stay warnings.
  - The sandbox quota logs `sandbox.quota.unreadable` when reviews must wait because the quota is unreadable, and `sandbox.quota.readable` with the wait time when they can start again.

- GitHub commit contributors who stayed unlinked now link to their user, on commits enriched from now on, when that user is already synced.
- When GitLab refuses a workspace's credential, the first full sync of that workspace now stops. Before, it continued and asked GitLab for each repository. Each refused request wrote an error with a stack trace to the server log. The scheduled sync already stopped this way.
- The GitLab sync of a group's issue types no longer holds a database connection while it waits for GitLab, including while it waits out a rate limit.
- The GitHub issue and pull request syncs and the historical backfill no longer hold a database connection while they ask GitHub for the rest of a long comment conversation, including while they wait out a rate limit.
- The server's check that a database read stays inside one workspace now inspects more reads of issue and pull request comments. Reads that sync needs across workspaces are named one by one. A read of an issue's comments by the issue's id still relies, as before, on the code that found that issue within the workspace.
- The server's check that a database read stays inside one workspace now covers most reads of issues and pull requests. Reads that sync and review need across workspaces are named one by one.
- Historical backfill compares a repository's stored pull requests with the provider without stopping on the workspace check. That stop could end a workspace's scheduled GitHub backfill, so later repositories stayed unprocessed, and it could leave a manual backfill's history check undone.
- The server's check that a database read stays inside one workspace now inspects the reads behind the merge readiness context that a review receives. The four reads of one pull request that review needs are named one by one: each reads a pull request that was first found within the workspace.
- Missing webapp assets and runtime configuration files no longer receive a year-long immutable cache policy during an upgrade.
- The bundled NATS broker is now 2.14.9. It removes a high-severity zlib finding from the broker image and includes the Go 1.26.10 certificate fix. JetStream data and configuration carry over with no action.
- The server's check that a database statement stays inside one workspace now covers the OAuth sign-in state store. Two statements are exempted by name: the read that checks that a new sign-in state is unused, and the daily deletion of expired sign-in states.
- A timeline of reviews, such as the one on a practice's Observations tab, now draws one unbroken line through every dot. Before, the line broke just above each dot after the first.
- Pages report a connection error instead of waiting indefinitely when you’re offline. Changes attempted offline fail immediately and do not replay when the connection returns.
- A practice review that stops with some practices still without a result, for example because one practice reached its deadline, no longer looks like a failed sandbox in the worker log. The worker logs it at INFO as `partial`, and `sandbox.review.without_result` names each open practice by its position and stop code, such as `practice=9 program_stop=deadline`. The `sandbox.exits` metric counts it under the reason `partial` instead of `error`, and `agent.job.stage.duration` times its sandbox stage with the outcome `partial` instead of `failed`. As before, the next attempt continues the review with only the open practices and spends no retry.
- After a quiet period, the first tool call of a conversation no longer fails with "Try again once". A waiting sandbox that reached its time limit now leaves the pool and is replaced, and its failed Pod no longer stays in the sandbox namespace.
- A practice's Guide tab now heads its introduction **At a glance** and its longer guide **Practice guide**. Each heading shows its read time, such as _4 min read_. The Guide tab no longer shows the timeframe, as a guide does not change over time.
- The introductions of the Practice profile's levels now sit behind an info button (i) beside the heading. Each level starts with its content, and a screen reader still reads the introduction. Each (i) opens with a one-sentence answer. It opens at once when another (i) was just open, and it fades in without sliding. The tips on Practices across the workspace are shorter too. The line under the tabs of a practice is gone, as the tab names say what each tab holds.
- Every practice group now shows the same folder icon, and every practice the same clipboard icon. The icon says which level a name belongs to, and the group's color still tells the groups apart. A practice whose group is not known keeps its icon in a neutral color. The group editor still previews the icon an admin picks.
- The Practice profile now heads its feedback cards **Your recurring feedback patterns**. The heading says what a card is: one pattern seen more than once across your work. The sentence under the heading is gone.
- Trends now read **Increasing baseline**, **Decreasing baseline**, **No clear baseline change** and **No baseline yet**. A trend's sentence first says in plain words whether your recent work meets the practice more or less often than before. For a practice, it then says what it compares: your last four reviewed pieces of work with the four before them. For a group, it compares practice by practice. Without a trend yet, the sentence says what a trend needs and promises nothing more.
- Send feedback opens the same form directly on every screen size. Describe the problem or idea without choosing a category. Page details are optional, and incomplete forms explain what is missing. A short receipt confirms a saved report and links to Your reports, also available in the account menu.

  General feedback can become a public issue when it describes an actionable problem, you allow sharing, and the privacy checks pass. Ordinary accounts can submit up to five reports per UTC day across workspaces. Instance admins are exempt from this daily cap. Existing pacing and drafting limits still apply.

  Maintainer publication keeps the checks for a clear, actionable issue in force. A short notice confirms when you keep a report private.

- Product feedback no longer accepts a private repository as its public destination, and a public repository that later turns private stops feeding its issue titles to the model. A report now moves on after 10 minutes without a worker: it becomes a private issue or stays saved for the admins, instead of waiting forever. On a private issue, the **Possibly related** link now points to the public repository where that issue lives. A report that is not on GitHub no longer claims that the admins have it or got an email, because an instance without email delivery sends none. It now says the report is saved for the admins, who read it in the admin console.
- The server's check that a database read stays inside one workspace now inspects more reads of pull requests and of the people and teams asked to review them. Reads that sync and review need across workspaces are named one by one. A read of a pull request by its id still relies, as before, on the code that found that pull request within the workspace.
- Operators can reapply later person-erasure decisions before processing resumes after a database restore or broker replay. Start the server with the `erasure-recovery` profile and a private recovery manifest as the backup and restore guide describes. Missing input and unfinished erasures stop startup.
- Replayed webhook events preserve newer issues, pull requests and Outline documents. Webhook timestamp ties keep the stored work unless a push proves the next head. A fresh provider read can settle issue updates that share a timestamp. Outline checks current provider state before it applies an undated delete or archive.
- The server's check that a database read stays inside one workspace now inspects more reads of repositories. Reads that sync and monitoring need across workspaces are named one by one. A read of a repository by its id still relies, as before, on the code that found that repository within the workspace.
- Person erasure retries a temporary database or connection failure once and keeps completed store receipts. A repeated or permanent failure stops visibly for an instance admin to resume. Account deletion logs now identify unfinished erasure without promising a retry that cannot run.
- The server's check that a database read stays inside one workspace now inspects more reads of pull request reviews, review comments and review threads. Reads that sync needs across workspaces are named one by one. A read of a pull request's reviews by the pull request's id still relies, as before, on the code that found that pull request within the workspace.
- The shell tool of a practice review now runs with a minimal environment: the search path, the home and scratch directories, the locale and the sandbox's Git settings. The model proxy also bounds each review attempt on its own: it refuses a review's model calls past twice the calls and output tokens that the review's practices may take, so an attempt's cost no longer depends only on the review runtime. Scan reviews keep their budget.
- The GitHub pull request sync and the historical backfill no longer hold a database connection while they ask GitHub for the rest of a long review thread list or the rest of a thread's comments, including while they wait out a rate limit.
- A review in your Practice profile is now headed by the work's title and then its number as the provider writes it. Examples are _Add rate limiting #19_ on GitHub and _Add rate limiting !19_ on GitLab. **Reviews of your work** lists the work the same way. In a review's table of practices, the practice now comes before the outcome. The filters follow that order: group, practice, outcome.
- A build of the server image no longer fails when GitHub takes more than 5 seconds to start sending the Java runtime or another buildpack download. The build now waits up to 60 seconds.
- The server image now runs Java 21.0.13, and its launch tools are built with Go releases that carry the current security fixes.
- The server image's Java launch helper now uses the fixed `golang.org/x/net` release, so a new advisory no longer stops server image builds.
- Storing a Slack message no longer holds a database connection while Hephaestus asks Slack who wrote it, including while it waits out Slack's rate limit.
- A GitHub team sync that GitHub stops partway, for example at a rate limit, no longer removes the team members and repository permissions it did not reach. They stay until a complete sync says they are gone.
- The GitHub team sync no longer holds a database connection while it waits for GitHub, including while it pages through large teams and waits out a rate limit.
- The agent image now carries the tools program of [ADR 0068](docs/decisions/0068-reviews-and-heph-run-on-one-agent-runtime.md), which can serve a Unix socket or a TCP port. Nothing starts it yet, so no review or conversation changes. No operator action.
- The webhook role no longer receives the database login, the encryption keys or the PostgreSQL CA, and its network policy no longer reaches the database. It has not used them since it stopped reading the database, so a compromised receiver now exposes less. You do not need to change any values.

## 1.0.0-rc.3

### Minor Changes

- Two new alerts show when the database connection pool makes requests wait. `HephaestusDatabaseConnectionTimeouts` fires when a role could not get a database connection in time, so a request or a job failed. `HephaestusDatabasePoolSlow` fires when more than 5 % of a role's connections took longer than 50 ms to get for 30 minutes, which misses the sizing target. Load the rule file of the release to get them.
- Operators can now read the 95th percentile of each API route, of review durations and of conversation turns. `http_server_requests_seconds` has buckets from 25 milliseconds to 10 seconds instead of one bucket at 2 seconds. `hikaricp_connections_acquire_seconds` has buckets from 1 millisecond to 30 seconds. `agent_job_duration_seconds` now has buckets from 1 second to 4 hours, so reviews that run for minutes no longer all land above the top bucket. `mentor_turn_first_token_seconds` and `mentor_turn_duration_seconds` follow the same pattern. A query that reads a bucket of the old lists, other than `le="2.0"`, must change to the new bucket values. A new objective, 95 % of Activity reads within 1 second, has the alerts `HephaestusActivityLatencyBudgetBurnFast` and `HephaestusActivityLatencyBudgetBurnSlow`. Load the rule file of the release to get them. Each label set of the API meter now exports 13 series instead of 5.
- The bundled NATS broker now requests and is limited to 1 GiB, instead of a 1.5 GiB request and a 3 GiB limit, and the chart sets its `GOMEMLIMIT` to 80 % of its memory limit. Without that soft limit, catching up several streams at once could fill even a 3 GiB limit with heap and get the broker stopped. With it, a catch-up only takes longer. On a single node of 32 GiB, this frees 0.5 GiB of requests. The 16 GiB overlay no longer lowers the request, so it reserves 0.5 GiB more. **Operators:** if you set `nats.resources` yourself, give its memory request and limit the same size in `Mi` or `Gi`. `GOMEMLIMIT` follows that limit.
- The number of reviews that run at once now follows the memory that your sandbox nodes give review Pods, instead of a fixed count per worker. The chart divides `worker.sandbox.reviewMemory` by one review Pod's request and its RuntimeClass overhead, sizes the reviews quota for that many reviews, and lets each worker run as many of them as its memory limit holds. When a review Pod requests less, more reviews run in the same memory, with no change to your values. The default of 3840 MiB keeps 10 reviews. A single node with `small.yaml` now runs five reviews at once instead of one, and keeps its 32 conversation turns. **Operators:** remove `worker.reviews` from your values file. To keep the same number of reviews, set `worker.sandbox.reviewMemory` to your old `worker.reviews` times your worker replicas times 384Mi plus `worker.runtime.podOverhead.memoryMi`. The check on the worker's memory limit now also counts the 128 MiB of direct memory that the JVM takes from the heap, which the old check left out. One review needs a limit of at least 1023 MiB, and 2 GiB holds 57 reviews. A worker memory limit that the old check passed can now hold fewer reviews, and a limit below 1023 MiB stops the render with that minimum. Such a worker never had the heap that the old check promised to its reviews. To keep a worker's reviews, raise `worker.resources.limits.memory` by 128 MiB.
- Operators can turn on browser fault reports, so the errors that readers meet in the browser reach the server's logs and metrics. The setting is off by default. Turn it on with `BROWSER_FAULT_REPORTS=true`, or `config.browserFaultReports: true` in the Helm chart. In the EU, this can require consent or a documented legal basis, so read [Browser fault reports](https://docs.hephaestus.build/admin/legal-pages#browser-fault-reports) first.

  When it is on, each page reports an error that no code caught and a promise that failed with no handler, also before sign-in. The server writes each failure as a `browser.fault` log record and counts it in `browser_faults_total`. A report has no error message, page address or identifier of a person or workspace. The new alert `HephaestusBrowserFaultsRising` fires at twenty failures of one kind in one hour. [Browser faults](https://docs.hephaestus.build/admin/metrics#browser-faults) lists the fields.

- Browser fault reports now cover more failures. A page reports an error view that it showed instead of its content, and a part that it rendered again after it failed. It also reports a script that did not load, and a request that failed with a 5xx status or did not reach the server. A failed request carries the trace id that the server returned, so `browser.request.trace_id` finds every server log record of that request. A not-found or no-access view and a request that the reader cancelled are not failures. If your privacy notice uses the text from [Browser fault reports](https://docs.hephaestus.build/admin/legal-pages#browser-fault-reports), update it to the new text.
- A worker now runs as many reviews as `worker.reviews` says, while its memory limit holds them: the chart refuses a value that does not fit. Before, a worker stopped at one less than its processors, at 16 reviews and at 4 compositions at once, whatever the setting. The composition limits and the threads that the heap leaves room for now follow `worker.reviews`. Up to 8 reviews, the composition limits stay as they were. A review sandbox now requests 50m of CPU instead of 100m, which leaves `conversationTurns: auto` more room. Operators take no action.
- Practice feedback is checked as a complete package before it is accepted for publication. Checking a draft does not send or save its feedback. Publication checks permissions and evidence again, and approval still applies where required.

  Pull and merge request feedback uses one review submission for its summary and notes. Interrupted private drafts can be resumed without posting separate discussions, and uncertain submissions are read back before any retry. Existing feedback keeps its provider references for withdrawal and correction.

- A practice script can no longer report a result that it decided without its evidence. A script that catches a failed read, or reads a record that was not captured, and then returns its own result stops with the reason "Decided without its evidence". Earlier, such a script could record Not met or Could not determine about the work. The labels for an unavailable or refused read also no longer blame a model.

  **Operators:** if a practice script of yours catches a read failure and returns its own result, it now stops with that reason. Let the review decide with `ctx.review`, or let the failure end the script.

- Conversations with Hephaestus now have a retention limit. Each message, answer and digest is erased in the two weeks before it is 400 days old, as a deleted message is. What Hephaestus read during an answer, which can copy messages from monitored Slack channels, is erased with the workspace's Slack retention (30 days by default) and when Slack is disconnected. **Operators:** the first weekly runs after the upgrade erase every older entry, and every such tool result older than the Slack retention. To keep conversations longer, set the Helm value `config.conversationRetention` (environment variable `HEPHAESTUS_MENTOR_CONVERSATION_RETENTION`), for example `P730D`, before you upgrade.
- A review no longer reads a partly synced discussion as the whole discussion. When a sync does not reach the end of a pull request's threads, reviews or comments, capture now reports them as partial, so no practice can conclude that nobody commented or that every thread was resolved. A practice that needs the whole discussion stops with its recorded reason until the next read finishes it. A sync stopped by a rate limit now reports that and retries the same window, instead of reporting success. A past-work scan now reads every thread and comment of a pull request, not only the first page.

  **Operator step.** GitHub pull requests whose threads, reviews or comments end exactly at the size of a first page start as not read whole, because a past sync may have stopped there. The next sync of each settles it. GitLab merge requests are settled by their next sync and have no repair step. To settle unchanged ones now, repair the repository's historical scan from the admin console. It reads the repository again, which uses provider quota.

- A stopped practice review can continue without repeating practices that finished. It keeps the recorded model usage from earlier attempts. Results become visible together after the review seals.

  The private review runtime stages each completed practice at `/internal/llm/stage-result`. Clients that call `/internal/llm/admit-results` must send `reviewId`, `jobId`, `attempt` and `contractVersion`, and omit `results` and `nonResults`. The server and bundled runner update together.

- A provider's rate limit now slows every call to that model instead of failing it, with no setting. Every model has a call pool from the start. The pool learns how many calls in flight the provider serves: it rises while the provider keeps up, falls when the provider answers 429, 529 or a 503, and honours `Retry-After`. Calls wait and ask again, and a provider's refusal reaches a caller only when the wait would be too long or the account has no quota left. Conversations keep a quarter of the limit, and one wide review no longer holds more than its share while another waits.

  **Operators:** remove `interactiveReserve` from calls to `/api/admin/llm/call-pools`, because the limit now sets the reserve. An existing `maxConcurrentCalls` stays as a ceiling on the learned limit. New metrics show the limit, the waiters, the grants and the refusals that callers never saw.

- `hephaestus-keys.sh --export-keys FILE` now backs up the keys that a restore needs to a new file that only you can read, and `--check-keys FILE` proves that a kept copy still matches the release Secret. Both print key names, never a value, and change nothing in the cluster. The export refuses to overwrite a file and refuses a Secret without its encryption keys. The one-host installer now ends with the export command.
- Operators can now see whether feedback reaches each destination, and how long a developer waits for it. `practice_feedback_settled_total` counts feedback that is delivered, withheld, failed or rejected, per destination, with the reason for withheld feedback. `practice_review_first_delivery_seconds` measures the time from a push or a request to the review's first posted feedback. `practice_feedback_oldest_waiting_seconds` gives the age of the oldest feedback on the work that waits for its first post. Three new alerts use them: `HephaestusFeedbackDeliveriesFailing` fires when three deliveries to one destination fail in one hour, `HephaestusFeedbackDeliverySlow` when more than 30 % of the reviews of six hours post their first feedback later than 30 minutes, and `HephaestusFeedbackDeliveryStalled` when feedback on the work waits more than two hours. Load the rule file of the release to get them.
- Operators can now see whether feedback reached the work when Hephaestus was not sure that its write landed. `practice_feedback_readback_total` counts each such check by provider and by what it showed: the feedback was found, proved absent, or still unknown. A new alert, `HephaestusFeedbackReadbackUnknown`, fires when a check could not tell, because that feedback may be missing or could be posted twice. Load the new rule file to get it.
- A self-managed GitLab on a private network can now connect. Set `config.scmPrivateHosts` (`HEPHAESTUS_SCM_EGRESS_PRIVATE_HOSTS`) to its host name or address, and open it with `networkPolicy.scmEndpoints`. The list is empty by default, so every other install keeps refusing private addresses, and loopback, link-local and known cloud metadata addresses stay refused on all installs. Every GitLab API call and sign-in request now checks the address when it connects, so a GitLab that resolves to a private address must be on this list after the upgrade. Git fetches through an HTTP proxy, or with certificate verification turned off, are now refused.
- On a terminal, the one-host installer now asks for each value that a first install lacks. It asks for the release, the host name, the e-mail address, the GitHub OAuth app and its client secret, and your GitHub login. It prints the two URLs to enter at GitHub, does not show the secret, and puts your numeric GitHub user ID in the admin list. A run without a terminal asks nothing. `--render-site` prints the `site.yaml` that a first install would write.

  The installer no longer writes or keeps a `site.yaml` without a login provider: such an instance starts, but nobody can sign in to it.

  **Operators:** a scripted first install now needs `--github-client-id` and `GITHUB_OAUTH_CLIENT_SECRET`. A repeat run stops if your `site.yaml` names no GitHub or GitLab login provider. The migration guide gives the fix.

- The one-host install now uses one signed download. Each release publishes `hephaestus-k3s-<version>.tar.gz` and its `.sigstore.json` signature in place of the eight `k3s-*` files. Download the two files, run one `cosign verify-blob` with the release workflow identity, then run `tar xzf hephaestus-k3s-<version>.tar.gz && sh k3s-install.sh`, as [Install on one host](https://docs.hephaestus.build/admin/k3s) shows. **Operators:** a script that downloads the single `k3s-*` files of a release must download the bundle instead.
- A new installation now starts from one database baseline, the schema of 1.0.0-rc.1, instead of replaying the 0.x migrations.

  **Operators:** A database on 1.0.0-rc.1 moves to the baseline by itself in the next migration, and only when its schema equals that release. If it differs, or if a later build ran on it, the migration stops, changes nothing and lists what it found. A database from before 1.0.0-rc.1 is refused: install 1.0.0-rc.1 and complete its upgrade first.

- The HTTP API has two page shapes. A list that a person pages through returns `{content, page, size, totalElements, totalPages}`. A long append-only list returns `{content, nextCursor}`. The audit trails and dead letters now read forward with a cursor, so a change that arrives while you load more no longer repeats a row.

  **Operators:** Before you upgrade, update each script or integration that reads a paged API list. See the migration guide for what changes on which endpoint. The web app and the browser extension need no change.

- Pages open sooner after you sign in or reload. `GET /user` now includes the account's consent status (`consent`), so a client knows whether the first-login notice is outstanding without a separate request.
- Your Practice profile has a guided tour. Select **Take the tour** to learn how your work becomes feedback and how to read your page, in chapters you choose. You can stop and continue later. It combines your real data with examples, and it labels each example.
- Practice scripts now have a small public API that holds for a major version: `@hephaestus/practice-scripts`, with `/scm`, `/chat` and `/docs`. A script can import nothing else. A script that imports an internal file stops, names the import, and its practice is withheld with the reason "Not a runnable script". The bundled scripts move to this API and send the same input to a review. `leaves-the-code-clean-with-intent-revealing-comments` no longer stops on a change with an Objective-C file.

  **Operators:** rewrite any custom practice script for this API. The upgrade notes list the changes and a query that finds such scripts.

- A review no longer starts a model session for five practices when the captured change proves they cannot apply. Three practices about a merge record Does not apply on work that has not merged. **Keep the test suite honest** records it when no changed path or line marks a test. **Change dependencies deliberately** records it when no changed file can declare a dependency. Requested reviews of open pull requests save those sessions. An author of a practice can now also choose the condition **The work has merged** under Applies when. **API clients:** the definition options can now list the condition kind `MERGED`, and a definition can carry `merged: true` in `appliesWhen`.
- A self-managed GitLab with a certificate from a private CA can now connect. Name a Secret with the CA in `config.privateCa.existingSecret`. The server and the worker trust it for sign-in, API calls and Git fetches, and the public CAs stay trusted.
- When a page fails to load, it now shows a reference, such as `Reference 4bf92f35`, and a button that copies it. A reader can give the reference to their instance operator, who finds every log record of that request with it. Every problem response from the API now carries the same ID as `requestId`, next to the `X-Request-Id` header. [Correlating a request](https://docs.hephaestus.build/admin/monitoring#export-traces) shows the search on Kubernetes.
- Operators can file product feedback automatically as GitHub issues in their own public and private repositories.
  GitHub filing is off by default. Nothing leaves an instance until its operator names a repository.
  Reporters choose whether an issue can become public and have five minutes to keep it private before filing.
  Privacy and security checks keep other reports private. Admin email remains the fallback when a report is not on GitHub.

  To enable filing, first update your legal text to name GitHub and the model provider and record the lawful bases.
  Install the instance’s GitHub App on both repositories with Issues: read and write.
  The private repository must be private and have the same owner as the public repository.
  Choose a model and a daily draft limit. Use Pause to stop new filing while withdrawal and erasure cleanup continue.

- You can now follow your product feedback after you send it. When your instance files product feedback on GitHub, the first report asks whether it may become a public issue, and later reports show the choice as a switch for that report. After you send, the dialog says where the report is going, and a public report waits 5 minutes so you can keep it private or edit the drafted issue. **Your product feedback** in the header menu lists your reports, links their public issues, and lets you make a public issue private or allow a private one to become public. User settings has a **Product feedback** section for your choice and for an opt-in mention of your GitHub account. Instance admins set the repositories, the drafting model, the daily draft limit and a pause switch under **Admin → Product feedback**, see their health, and retry reports that did not file. The header menu no longer links to the Hephaestus issue tracker.
- You receive email updates when your product feedback becomes a GitHub issue, gets a comment, or changes status or visibility. You can turn these emails off in your email settings or unsubscribe from an email.
- A new release script, `hephaestus-keys.sh`, creates the release Secret on any cluster. It generates every key that you do not choose, keeps the keys that exist, and prints no value. You no longer write each key by hand before the first `helm upgrade --install`. Run it once from your workstation, also when Git holds your release: the chart never generates a key. With your own PostgreSQL or NATS, `--external-database` and `--external-nats` take their login from the environment. For your own PostgreSQL, the script makes new encryption keys only with `--new-keys`, because new keys cannot read existing data. `--backups` generates the passphrase for a new backup repository. The script is part of the signed one-host bundle, and the one-host installer uses it too.
- A feedback link that Hephaestus posted on a pull request or issue before 0.94.1 no longer opens that feedback. If you follow one, you see "We could not find this page" and a "Go to the home page" link, so you can continue from there. The feedback itself is not deleted. Links posted since 0.94.1 work as before. API clients: `GET /workspaces/{workspaceSlug}/practices/items/legacy-feedback/{artifactKind}/{artifactId}` is removed.
- GitLab events reach Hephaestus only through the hook that each workspace's GitLab connection registers. The shared `POST /webhooks/gitlab` endpoint is removed, and `WEBHOOK_SECRET` now verifies GitHub webhooks only.

  **Operators:** Before you upgrade, delete each GitLab group or project hook whose URL ends in `/webhooks/gitlab`. Keep the hooks under `/webhooks/gitlab/connections/`. Hephaestus registers a missing connection hook again on its own.

- Sandbox workers now require user namespaces. Every sandbox Pod uses a private user mapping, including when an optional RuntimeClass is configured.

  **Operators:** Before upgrading, ensure that every sandbox node supports Kubernetes user namespaces: Linux 6.3 or later and a compatible container runtime, such as containerd 2.0 or later. If you use an unqualified RuntimeClass, including gVisor, clear `worker.runtime.runtimeClassName` to use the default runtime or qualify a compatible runtime first. A worker starts no sandbox until its isolation probe confirms a private user mapping.

- A review that takes several attempts on a slow AI provider now shows that it is continuing, and how many of its practices are finished, such as "76 of 200 practices finished". Before, it switched between waiting and running for hours with no sign of progress. You see this on your Practice profile, and workspace admins see it in the review queue, the list of reviews and each review. Observations still appear when the whole review finishes.
- Operators can now see how practice reviews end. `practice_review_ended_total` counts each review by its status and stop reason. `practice_review_items_ended_total` counts its items by their last state, with the reason for each withheld item. A new alert, `HephaestusReviewsIncomplete`, fires when more than a quarter of the item reviews of six hours do not end complete. Load the new rule file to get it. Each runtime role also exports `application_build_info`, which names the release that each process runs. The observability guide now lists the questions that the signals answer, the questions without a signal, and the objectives for 1.0.
- A practice review now sets its own pace, so it accepts any number of practices. It starts the next practice while the model provider answers and the review's Pod has memory for it, and it stops widening when a call has to wait. **Operators:** remove `PRACTICE_REVIEW_PRACTICE_CONCURRENCY`, because Hephaestus no longer reads it. If you set `PRACTICE_REVIEW_PRACTICE_MODEL_CALLS` or `PRACTICE_REVIEW_PRACTICE_OUTPUT_TOKENS`, multiply the value by 3: each practice now gets exactly what you set, and the defaults are 36 and 48000.
- A workspace's reviews are no longer held to a fixed number at once. Hephaestus starts the next review when a worker and its sandbox quota have room, and the model's call pool shares the calls fairly between workspaces. **Operators:** stop every role for this upgrade. The **Max concurrent reviews** setting of the practice-review model assignment is removed, with its stored value.
- `hephaestus-keys.sh --rotate` now replaces a key whose rotation needs only a new value and a restart. For `HEPHAESTUS_AUTH_STATE_COOKIE_KEY`, it puts a new value in the release Secret and restarts the server. For `WEBHOOK_ROUTING_SECRET`, it keeps the current value as `WEBHOOK_ROUTING_PREVIOUS_SECRET` and puts a new value in place. It then restarts the webhook role, and it restarts the server only after the new webhook Pods are ready. It refuses a second routing rotation while a previous value is set, because that would stop the hooks that the previous value signed. Every other key keeps its own procedure on the Secret custody page.
- A practice script now ends when it calls `ctx.review`, so a review holds less memory while the model works. Code after `ctx.review` no longer runs, and the review's result is the practice's result.

  **Operators:** if a practice script of yours changes the result after `ctx.review`, move that logic before the call or into its directions.

- The shipped alert rules now include service level objectives, as burn-rate alerts: 99.5 % of API requests get no server error, 99.5 % of API reads finish within 2 seconds, and 75 % of page loads show their main content within 2.5 seconds. A fast burn pages, and a slow burn warns. To support the read objective, the server's `http_server_requests_seconds` metric now has one bucket at 2 seconds, which adds two series for each combination of route, method and status that the server already reports. Load the new rule file from the release that you run. The page load objective needs page experience metrics on.
- On the `small` profile, Slack and Outline deliveries now stay in the broker for 72 hours at most, not seven days. They carry personal content that an erasure request cannot reach in a stream. A new alert, `HephaestusWebhookStreamPastAgeBound`, reports a stream that holds deliveries past its setting.

  **Operators:** on an existing `small` installation, set `webhook.stream.allowDestructiveLimitUpdates` to `true` for one upgrade. See the migration guide.

- An upgrade from 1.0.0-rc.1 needs every role stopped before the migration, because 1.0.0-rc.1 cannot run on the new schema.

  **Operators:** back up, stop every role, run the migration of this release, then start every role from it. To roll back, restore the backup: there is no in-place downgrade. The migration guide gives the steps.

### Patch Changes

- Starting a review of a pull request or issue with many practices is faster. Hephaestus now reads the review scope, the workspace members and the people on the work once per review instead of once per practice, so other events of the same workspace wait less behind it.
- Deleting an organization or a person now also removes their organization memberships. The upgrade first moves memberships that earlier GitHub webhooks stored under GitHub's organization id to the stored organization, keeping the role from the full sync where both exist. It then removes memberships whose organization or person no longer exists. Each connection audit entry now records its workspace, taken from its connection.
- A model provider that stops answering without an error now slows its callers too. Some providers and gateways send the start of an answer, and then nothing or only an error event. The call limit now falls when a stream ends without content, or when it waits for its first content longer than the provider's usual first token allows. Such a call no longer raises the limit. The first-token time now counts only text, reasoning or a tool call, so an empty or failed stream cannot make the provider look faster than it is.
- The one-host installer no longer stops at "Waiting for cert-manager to issue the certificates" when cert-manager has not yet given a certificate a status. It now waits for the certificate for as long as before, and a wait that runs out names what kubectl last reported.
- The GitHub sync of a repository's own details no longer holds a database connection while it waits for GitHub, including while it waits out a rate limit.
- Pull request review times are now stored with their time zone, like every other time Hephaestus stores. Erasing a person or deleting an issue or a review comment no longer scans whole tables to check what still refers to it. The upgrade rewrites the pull request review table once and removes an unused index from the commit file table. It builds six of the new indexes without blocking writes. The two indexes on the sign-in audit log briefly block writes to that log while they build; the log is small.
- The server now counts the database reads that a broad tenancy exemption lets through, in the `tenancy.bypassed_violation.total` metric, by the code that holds the exemption. Nothing is refused, and nothing else changes.
- A trace now follows a provider event from the webhook request through the message broker to the server that handles it. Before, each provider call that the handling made started a trace of its own, so a slow sync or webhook could not show which calls it waited for. The server opens a `process <stream>` span around each event, and the provider calls of that event are its children.
- Voice control and screen readers now get names that start with the words the screen shows. This covers the Practice reviews tabs and figures, the Account button, the AI models rows and model choices, the date range filter and its calendar days, the problem buttons of a review, the scan filters, the reset of a group's feedback mode, the back link of the admin sidebar and Disconnect in Linked accounts. While an account disconnects, its button now says "Disconnecting…".
- Activity loads faster, most of all for the "All time" range, which could take several seconds in a busy workspace.
- Workspace activity, your Activity page and a person's activity now load quickly in large workspaces, where they could time out before.
  Hidden members stay hidden as before.
- Repository syncs put far less load on the database: the activity repair after each sync reads only that repository's work, a slice at a time.
- Activity now says when a sync is still running, so an empty list during a first sync no longer reads as no work. New work appears without a reload while the sync runs.
- A model server on your own GPUs, such as vLLM, no longer gets overloaded. Such a server queues calls and refuses none, so a call limit that learned only from refusals kept rising while answers started later. The limit now also falls when even the fastest calls wait for their first token, and it settles where total throughput peaks. No setting is needed. A new pool starts at 4 calls in flight. New metrics show the first-token time and its baseline.
- Model calls that wait for a busy model hold the shared call limit's lock for less time. Each worker's admission round no longer rewrites every waiting call four times a second, because the regular lease renewal already keeps waiting calls alive.
- Cancelling a practice review now also cancels its queued or running job. Before, the job kept its status until it timed out, so the review could stay busy after you cancelled it.
- A review whose source capture fails for a moment on a later attempt now runs again instead of failing, and it keeps the practices that it already finished. Before, one failed capture ended the review and withheld every practice that was still open.
- The chart now refuses `config.monitoring.timeframeDays` above 365 and `config.monitoring.cooldownMinutes` outside 1 to 1440 at install. The server already refused those values at start, so a failing Pod becomes a clear install error. On a bundled database without an explicit `max_connections`, the chart now sets what the role pools need, which is 164 at the defaults with workers on. Before, the database allowed 128 at its default memory, so connections could fail under load. PostgreSQL restarts once during the upgrade if you have not set this value.
- Feedback on your commits now looks forward. It names the pattern, gives one better subject from your own change, and asks for that form in your next commits. While your pull or merge request is open, or where your repository squash-merges, it points you to the title or squash message. It no longer asks you to reword, rebase, squash or force-push commits you already pushed. A committed secret stays the one exception: purge it from history and rotate it.
- The server reads less from the database for each request and for each provider call during a sync. Reading a connection no longer also loads its workspace and the workspace's list of monitored repositories.
- Installs with a long conversation history keep recovering interrupted answers quickly. The check for answers whose worker stopped, and the count of busy answer slots, now read only the answers in progress instead of every stopped answer.
- Conversations write less to the database's write-ahead log, so busy installs need less disk throughput, replication bandwidth and backup storage. Keeping an answer in progress alive now updates its row in place, and model usage records are stored in the order they happen.
- When you ask Hephaestus about your practice review, it now names each practice as your practice page does, not by its internal identifier. It also finds the review of your pull request while that review still runs.
- When you ask Hephaestus about your practice review, it can now quote and link each problem that your practice page lists, without first opening the observation in detail. When it cannot show an observation's words, it says so, and it no longer tells you that the observation recorded nothing.
- A Hephaestus answer from a slow reasoning model that keeps writing is no longer cut off after five minutes. An answer may now take up to 15 minutes, and existing conversation model assignments with a five-minute timeout or longer move to 15 minutes. An answer whose model stops sending still ends early, and an answer that reaches the limit on model calls now says that Hephaestus could not finish it, not that it took too long.
- A result's coverage is now always what Hephaestus measured from its own reads. A result from an earlier release that holds counts that a script typed shows no coverage, and a scan does not reuse it. Admission already refused such counts, so no new result changes.
- Disconnecting an integration now reliably removes what Hephaestus set up at the provider: the GitHub App installation, the GitLab or Outline webhook, or the Slack token. Before, a restart or an unreachable provider at that moment left it in place without notice. If the provider stays unreachable, Hephaestus tries again for up to 24 hours. After that, the integration's page and an email to workspace admins say what to remove at the provider.
- The upgrade removes 11 database indexes that repeated another index on the same table, so writes to those tables do slightly less work. Reads use the remaining index, and the upgrade needs no action.
- Every GitHub and GitLab connection now stores its server URL. Before, a GitLab connection without one meant your configured GitLab for API calls but gitlab.com for people's source data. The upgrade stores the configured URL on such connections. Before you upgrade, check that `config.gitlab.oauthBaseUrl` names the GitLab that those connections use.
- A developer's practice page now shows all of their feedback. It stopped at the newest 20 cards, so an older open card could disappear, and the tab counts and the weekly digest read too low. Counts can rise after this upgrade, because they are now right. Review schedules that fall due together now open in the same tick, instead of 20 every five minutes. In a conversation, Hephaestus now knows when the team has more Outline documents or Slack threads than it was shown, so it does not treat the missing ones as absent.
- The Chrome extension no longer stops showing a report when the server sends an observation outcome or a kind of comment that this version of the extension does not know. It shows the value as unknown, and the rest of the report stays readable.
- The browser extension now says when your Hephaestus server is too old for it, in place of a report that cannot load.

  Chrome updates the extension on its own, so upgrade the server to keep up. The extension needs version 1.0.0 or newer, and version 1.0.0-rc.1 counts as too old. `/.well-known/hephaestus.json` now also names the running version.

- A practice that ends without a result, such as a practice script that does not load, now gets its own reason, and the review judges its other practices. Before, such a practice made every attempt of the review fail, so the review gave no feedback at all.
- Code in feedback on GitHub and GitLab now appears as code, and emphasis as emphasis. Before, the feedback showed the backtick characters around code, such as `` `false` ``. Names, references, commits, links, e-mail addresses, web addresses and math in the feedback appear as code, so a comment notifies no one. Only a reference that an administrator sets up for an issue tracker can still become a link.
- Feedback that Hephaestus posts on the work now marks where its disclosure footer starts. When Hephaestus checks what it posted, it reads the words and markers above that point. So a later change to the footer's wording or form leaves feedback that is on its way confirmed, not Unconfirmed. Feedback posted before this change is still read as before.
- If you follow a feedback comment on someone else's work, Hephaestus now says that its author is the one who can answer it, instead of suggesting that observations are hidden. **Why you see this** in a feedback comment now leads to a section that says why.
- The first admin on a new install can now create a GitLab or token-based GitHub workspace. Until now the request failed with "Connect exactly one GitLab account" or "Connect your GitHub account", because Hephaestus looked for a synced provider account, and nothing syncs before the first workspace exists.
- When GitHub refuses a workspace's personal access token, that workspace's sync now pauses until you replace the token. Before, every sync kept calling GitHub and logged an error for each call. Workspace admins receive one connection alert, and the GitHub token settings say that GitHub no longer accepts the token. Sync resumes by itself after you replace it.
- The GitHub sync of labels, milestones, collaborators and issue types no longer holds a database connection while it waits for GitHub. A slow or rate-limited GitHub no longer makes other requests wait for a database connection.

  An interrupted issue type sync no longer deletes the issue types that it did not reach.

  A new metric, `database_transaction_http_requests_total`, counts the requests to GitHub, GitLab and other services that the server sends while it holds a database connection, for each place in the server that opens a transaction.

- A GitLab merge request whose id matches an issue's id now syncs. GitLab numbers the two separately, and until now Hephaestus dropped such a merge request while the sync still reported success. The next sync brings in any merge request that was dropped.
- When a GitLab instance cannot answer the note checks of a deletion sweep, the server now logs one warning for each project instead of one for each issue and merge request. The new `gitlab_note_reconciliation_unverified_total` metric counts the issues and merge requests that the sweep could not check. The next reconciliation checks them again.
- The header shows the version on a pre-release too, and links to its release notes, instead of showing only "Production".
- A review that was cancelled before 1.0 recorded why now says that it was cancelled, not that it failed. Older reviews, results and events otherwise keep the values and wording they have.
- A review whose model stops answering now ends its attempt after two practices in a row go unanswered, instead of trying each remaining practice until the attempt's timeout. Its practices stay open, and the review is tried again later.
- Deleting or merging a repository, a person, a milestone or a label no longer scans whole tables to check what still refers to it. The upgrade builds 12 indexes for this without blocking writes. On a database of 700,000 activity rows, the largest index takes under a second to build.
- A data export that you request from this release on finishes when a server restart interrupts it. Before, the export stayed in progress, and every new export request failed with "An export is already in progress". An export that a restart interrupted before this release stays in progress.
- A practice review of an issue now keeps its findings. The reviewing agent could record a problem with a kind of proof that only file scans accept, and Hephaestus then withheld that practice without giving the agent a chance to correct it. The agent is now told at once, so issue reviews can reach feedback on the issue.
- The broker now compresses stored webhook deliveries, which takes the delivery stream to about 5 % of its disk use. A new install does this at once. After an upgrade, no stream is recreated: the broker compresses new blocks after its next restart, and stored deliveries stay readable until they age out. The stream limits still count uncompressed bytes, so keep your settings.
- The server's check that a database read stays inside one workspace is stricter for repository, issue, pull request, commit and team data. Such a read must now name the workspace it reads for, and a read that only mentions a workspace no longer passes the check.
- The database now refuses a queued model call that names no workspace. Only a call that drafts product feedback has none, and it cannot name one.
- Editing a model no longer loses its data-handling declaration. An API request that left out `operatedBy` used to clear the declaration, which took the model out of service for members who chose in-house or cloud models. Leaving out `operatedBy` now keeps the declaration. To remove it, send `clearDataHandling: true`. The admin form does this for you when you choose **Leave undeclared**.
- Feedback on error handling now applies one clearer standard. A catch of every exception that returns only `false` or null around work that saves, sends or signs in, with no record of the error, now counts as a swallowed failure. A catch of one named, expected failure, or a catch whose comment explains why it is safe, does not. The practice's guide now cites OWASP, SEI CERT, MITRE, Google, Go, Rust and React. If your workspace has its own error-handling practice beside this one, keep one and set Reviewed by of the other to Nobody, because two practices can still disagree.
- On a one-host install, cert-manager now runs at the same critical priority as Traefik. The release's roles can no longer preempt it during a restore or an upgrade, so certificate renewals keep running. The next upgrade with `k3s-install.sh` applies it.
- Marking an observation incorrect now withdraws only the comments that rest on it, on both GitHub and GitLab. Until now one mark withdrew every comment of that feedback, including correct findings. Removing the mark now puts the original words back in those same comments, without a new post or a second notification.
- Organization and team member webhooks from GitHub now address the stored organization, team and person. When Hephaestus has already synced the organization or team, a member added or removed on GitHub shows up in the workspace at once. Otherwise the next full sync adds the member.
- A pull request that changes a large text file, such as a lockfile over 2 MiB, now gets a review. Before, one such file stopped the capture, and no practice ran. The file is now named as not captured. Practices that need the whole change stop with their recorded reason, and the others still run. A finding can point into that file only through the diff it was given, not as a quote that Hephaestus can check. A large binary file no longer affects the review.
- The release's source CycloneDX SBOM now also lists the third-party static assets that Hephaestus ships, such as brand marks, and the patches applied to packages in the agent image.
  Each entry records the file's content hash, its license and the upstream source it comes from.
- The release's source CycloneDX SBOM now lists owned source files, their content hashes and licenses, and the upstream packages they derive from.
  Release capture verification rejects an inventory that omits, changes or retains a stale owned-file entry.
- Admin pages now say what they do not show. A running review of past work is always found, even in a workspace with many earlier ones, and the page says when older ones are not listed. The review scope lists every member, so a person past the first 100 can be chosen and its count of chosen people stays right. An audit log export over 10,000 events now tells you that the file holds only the newest ones. A link to a conversation message further back than the page reads no longer says the message may have been deleted.
- Feedback posted on GitHub no longer lets a mention, link or issue reference go live when the quoted text holds a run of 80 or more backticks. Code in feedback now shortens such a run to 79 backticks, so it stays code.
- A practice review that reads the checks of a pull request now sees them from its start, so it needs no extra model calls to read them before it records that the practice was met.
- A practice review that searches files with a pattern holding more than one `**` now finds every matching file. Before, it missed files whose folders between those `**` parts had a different depth.
- A workspace admin whose workspace has practice reviews off now sees that on Activity, with a link to Workspace settings. A new workspace starts this way, so its owner no longer lands on an empty page with no next step. The AI choice page also says in plainer words what can happen if you skip it.
- A practice script that sends a request id a second time now stops at once with its error. It could run on to the review's deadline if the first request had already been answered.
- Product feedback now attaches the page as its route, such as `/w/$workspaceSlug/activity`, instead of the address. A bug report still shows which screen it came from, but no longer carries your workspace's name or the IDs from the address.
- Public activity pages load faster in large workspaces. A change, such as hiding a person, shows the next time the page loads, not up to a minute later.
  A shared cache in front of Hephaestus no longer keeps public activity pages, so every anonymous page load reaches the server, within the public activity rate limit.
- A review that is still queued no longer runs on work that has moved. When a newer push or edit waits, the review stops as Replaced with no sandbox, and the next review of the work also runs the practices that the stopped review had selected, so a push does not lose them. A review that has started and a review that a person requested still run.
- When Hephaestus checks whether feedback reached the work after a write it was not sure of, it now finds the feedback by its hidden marker, its author and its place. Before, feedback posted with older escaping could stay unconfirmed. Feedback that an earlier release candidate posted is no longer reported as missing while it is on the work: Hephaestus shows it as unconfirmed until an admin checks it, and never posts it again on its own.
- Changing the Hephaestus address, a workspace's address or the feedback footer no longer leaves feedback that is on its way Unconfirmed. When Hephaestus checks what it posted, it now compares the words and its hidden marker, not the footer. It still never posts a copy again.
- When GitLab refuses a workspace's token, that workspace's sync now pauses until you replace the token. Before, every sync kept calling GitLab and logged an error for each project. The server logs the refusal once, and sync resumes by itself after you reconnect.
- A practice whose result says it searched the repository now hears which search counts when it has not searched yet. Such a result was withheld when the model searched in the shell instead of with its search tool, so its feedback was lost.
- Asking for another review of unchanged work no longer reviews it again. A practice keeps its observation when the practice, its model and everything it reads are unchanged, so the request makes no model call for it. If that holds for every practice, the review starts no sandbox. The review says which observations it kept from the last review. Feedback is not sent again for an observation that was kept. A `/hephaestus review` comment on a GitLab merge request now gets an answer in its thread when no feedback answers it: when nothing changed since the last review, and when the request is refused, with the reason.
- Five early practices that repeat catalog practices are retired: `pr-scope`, `commit-message-quality`, `pr-description-quality`, `error-handling` and `review-thoroughness`. They could tell a developer opposite things in one review, and they added model calls to every review. The upgrade changes only copies whose definition nobody edited, and it needs no action.

  If a copy has no review history, the upgrade deletes it. If a copy has review history, it stays with Reviewed by set to Nobody and feedback set to Off. Hephaestus stops reviewing it, its results stay, and its feedback cards leave the practice page. Its page in practice administration says why it was retired and how to bring it back: set Reviewed by to Hephaestus, remove the note and choose a feedback mode. `review-thoroughness` also needs review events that its kind of work offers, because its current event is not one of them. A copy whose definition you edited, or that the catalog owns, does not change, so it can still disagree with the catalog until you turn it off.

- A review sandbox now requests 384 MiB of memory instead of 640 MiB, so one node holds more reviews at once. Its limit stays 1,280 MiB, because a review of a large change can use more than it requests.
- When practice reviews cannot start because no review model is ready, Overview and Review settings now link a workspace owner to AI models, and tell other admins that a workspace owner chooses the model. Before, Overview led to Review settings, which only repeated the message.
- A practice review's model call now ends when the provider sends nothing for `hephaestus.mentor.turn.model-idle-timeout` (2 minutes by default), and the review tries the call again. Before, a provider that sent its response headers and then nothing held the call, and its place in the model's call limit, until the review's work time ended. The first-byte bound, `hephaestus.mentor.turn.model-first-byte-timeout`, now applies to a review's streamed calls too.
- A review whose results the server refuses with its own error now ends at once with the practices it already finished, and the other practices end with `EXECUTION_FAILED`. Before, the error read as an unreachable server, and the review ran again until its retries were spent. The new `HephaestusReviewServerError` alert fires on the first such error, so report it as a defect.
- The server takes OpenTelemetry 1.67.0, which fixes slow parsing of a crafted trace-state header (GHSA-ccrj-gw8r-854m). BouncyCastle, JGit, Bucket4j, the Slack SDK and the Markdown parser move to their current releases. Operators need no step: the server image changes with the release.
- The server takes Slack Bolt 1.53. Operators need no step: the server image changes with the release.
- If you are signed in but have no linked GitHub or GitLab account, a workspace you are not a member of now says that you need access. Before, it asked you to sign in again.
- Practice scripts that search changed code now skip comments and string text in C, Objective-C and PHP too, and they no longer read a one-line string or a regular expression literal as code. A practice can get a few more or a few fewer leads where a comment or a string held a match.
- A message deleted in a monitored Slack channel is now erased even when Slack's deletion event never arrived, for example after an outage. The nightly Slack sync also stores the new text of a message that was edited while events were lost. To check older messages, it uses up to `hephaestus.sync.slack.reconcile-request-budget` requests (30 by default) for each workspace each night, which can add 30 minutes to the nightly sync at the default request interval. If your Slack app has higher rate limits, raise this budget with the other Slack sync budgets.
- A review on a slow model provider now finishes in as many attempts as it needs. An attempt that finishes a practice no longer spends a retry, and the next attempt continues with the remaining practices. An attempt that finishes no practice still spends one.
- The server runs on Spring Boot 4.1.2 and Spring Modulith 2.1.2. Netty, Tomcat, Hibernate, the PostgreSQL driver, OkHttp, Vert.x, the NATS client and BouncyCastle move to their current patch releases. Operators need no step: the server image changes with the release.
- The API documentation moves to springdoc 3.2, and Swagger UI moves to 5.34. The API description that the server publishes does not change.
- The `small.yaml` profile now holds up to 6 GiB of GitHub deliveries instead of 4 GiB. A stream keeps deliveries for the shorter of its age bound and what its byte bound holds, so at 750 MB a day the old bound kept about 5.5 days, not the documented seven. The new bound fits the existing broker budget and volume, and it applies at the next start. A new alert, `HephaestusStreamConsumerStopped`, reports a stream that keeps undelivered events for 6 hours, which the backlog alert misses on a quiet stream. `HephaestusWebhookStreamNearByteBound` is gone: a stream at its byte bound is normal, and it fired during normal operation. `HephaestusWebhookRetentionBelowAgeBound` replaces it, and fires only when a stream keeps less than its age bound.
- Suspending or resuming a workspace while it is being purged no longer brings the purged workspace back. Installing the GitHub App on an organization from two events at the same time no longer fails one of them.
- Team label filters and team repository settings accept only repositories that the workspace monitors, and the team list shows only those repositories. A label or repository setting that names any other repository answers "not found", as if the repository did not exist.
- A new metric, `database_transaction_duration_seconds`, shows how long each database transaction holds a connection, for each place in the server that opens one. Use it to find what makes requests wait for a database connection.
- The webhook receiver no longer stops when several large deliveries arrive at once. Before, a few deliveries of about 25 MB at the same moment ended its process, and every delivery in flight was lost until the provider sent it again. The receiver now bounds the bytes that it holds at once and answers `503` for a delivery that does not fit, while small deliveries still pass. A new alert, `HephaestusWebhookReceiverBusy`, reports this. A delivery within a few hundred bytes of the 25 MiB limit also no longer fails at the broker: `nats.maxPayloadBytes` now defaults to 26279936. If you set this value yourself or use your own broker, raise it to at least that. The chart restarts the bundled broker for this change during the upgrade.
- The webhook receiver now answers `408` when a delivery's body does not arrive within 30 seconds. A sender that dripped a body could keep its connection and the bytes behind it for as long as it liked, because the connection's read timeout starts again with each byte. No provider waits that long for an answer, so real deliveries are not affected.
- The webhook role now requests 640 MiB instead of 1280 MiB. Its heap is sized from what this role loads, which frees 640 MiB on the node for each webhook Pod. If you set `webhook.resources` yourself, that value stays in force, and the same heap sizing gives it more room.
- `HEPHAESTUS_WORKER_CAPACITY_REVIEW_MAX` is gone. A worker no longer limits its reviews to one less than its processors: `worker.reviews` alone decides, and the chart refuses a value that the worker's memory limit cannot hold. If you set that variable directly, set `worker.reviews` instead.
- Each workspace request reads less from the database. The server now finds the signed-in person's GitHub and GitLab accounts in one read. Request logs no longer carry `context.installation_id`. Sync logs still carry it.

## 1.0.0-rc.1

### Major Changes

- Hephaestus 1.0 starts the 1.x upgrade guarantee. Self-hosting uses the Helm chart on Kubernetes or k3s. Docker Compose is for local development only. Reviews interrupted by the cutover resume with their stored results. An answer in progress ends with “Ask again”.

  **Operators:** Install 0.95.x on the Helm chart first, then follow [Upgrade from 0.x to 1.0](https://docs.hephaestus.build/admin/upgrade-to-1-0). Stop the application writers and their sandboxes before migration. Export survey results before the migration removes them. This cutover cannot run old application roles on the new schema. After 1.0, an upgrade that skips a release also stops every role.

### Minor Changes

- **Administration** now lists **Practices** first, so the count of feedback awaiting approval is at the top of the list. Under **Practices**, **Scans** now comes last. **Members**, **Team setup** and **Member onboarding** follow **Practices**, then **Integrations**, **AI models**, **AI usage** and **Audit log**. **Settings** is now called **Workspace settings**, the name its page already uses, and it is the last entry.
- Workspace admins see a **Setup summary** at the top of **Administration → Settings**.
  It shows whether members can get practice reviews.
  Its rows are repositories and their first sync, practice reviews, practices, a review model for each AI choice, the feedback mode, and the first review.
  Each row links to the page that changes it.
  A row that Hephaestus cannot read shows **Unknown**.

  **No workspace** offers **Create workspace** only to people whom the creation policy permits.
  Other people see that they must ask an instance admin.

- Conversation credentials bind to one live attempt. An expired credential cannot renew or finish an answer.

  **Operators:** Stop all roles before the 1.0 upgrade. Apply the database migration before you start the new release. Restore the verified backup to return to the previous release.

- A new conversation with Hephaestus offers three example questions about your workspace's practices. Selecting one puts it in the message field to change or send, so you see what you can ask before your first review.
- The single-node Kubernetes profiles now admit up to 32 conversation turns from the declared CPU budget. Provider calls keep their shared pool limits. Tools start on demand within the unchanged quota of ten tools Pods, including up to two warm Pods. Turns that wait for tools show their progress and record a wait duration.

  **Operators:** The `small` profile now stops the old worker before starting its replacement. The `small-16gib` profile keeps that strategy. Reviews and conversations pause during the drain and restart. Budget this deployment outage against the 99.5% availability target. An explicit conversation-turn count still overrides the automatic value. No Pod request or limit is reduced.

- **Operators:** Self-hosting uses the signed Helm chart on Kubernetes or k3s. The Compose installation files, backup units and deployment checks are removed. Move an existing installation with the 0.95 migration guide and install 0.95.1 before this upgrade.
- Release channels now apply only the verified Helm chart on k3s or Kubernetes.
  The reconciler no longer applies Compose stacks or manages Docker images.

  **Operators:** Move Compose installations to Helm before upgrading to 1.0.
  Install the 0.95.1 reconciler before promoting 1.0.
  Replace stack environment files with your chart values and cluster Secrets.
  Remove `HEPHAESTUS_STACKS` and `HEPHAESTUS_MIN_FREE_GIB` from the reconcile environment.

- Each release now publishes one signed chart lock, `release-vX.Y.Z.chart.json`, that names the chart digest, every image digest and the source commit.

  **Operators:** Move to the Helm installation on k3s or Kubernetes before you upgrade. If your own tooling reads release assets, switch it to `release-vX.Y.Z.chart.json` and its signature bundle: the image-only `release-vX.Y.Z.json` lock is no longer published. The release verification tools no longer check releases older than 0.75.0.

- Existing databases must complete the 0.95.0 migrations before this upgrade. Fresh databases still initialize automatically.

  **Operators:** Upgrade older databases to 0.95.0 with that release's signed images and upgrade instructions first. Do not use changelog synchronization to skip missing migrations.

- pgBackRest configuration now lives in `deploy/postgresql/pgbackrest.conf`.

  **Operators:** If you edited `docker/self-host/pgbackrest.conf`, move those edits to the new path before upgrading.

- Accidental node drains now stop before they evict the bundled database, broker, server, or only worker. Multiple workers still allow one eviction at a time. Workers normally drain for thirty minutes, with two more minutes for shutdown; the 16 GiB profile keeps its ten-minute drain.

  **Operators:** Use the planned node maintenance procedure to drain workers before you remove the release's disruption budgets. Reapply the verified release afterward to restore the budgets and replica counts.

- Webhook events now wait through database and provider outages without exhausting a retry budget. Permanent failures and exhausted unknown failures have a durable replay record. Workspace admins can replay their workspace's events through the API.

  **Operators:** Remove `hephaestus.integration.consumer.max-ack-pending` from your configuration. Each workspace and stream now processes one event at a time, with unlimited retries for temporary failures. Set retry base and maximum delays to at least one second. Unknown failures use `hephaestus.integration.consumer.poison.max-redeliver` (default 10). Apply the database migration before the server starts. Replay reads the original event from NATS and must finish within the stream retention period.

- Sandbox work now runs only in Kubernetes. Reviews and Heph use the chart worker and the cluster's sandbox resource limits. Large sandbox command output now arrives with its exit status and stays within the output limit.

  **Operators:** Stop every role and take a verified database backup before this upgrade. Run the new release through the Helm chart. Remove `HEPHAESTUS_SANDBOX_RUNTIME`, all `SANDBOX_DOCKER_*` keys, `DOCKER_GROUP_ID`, `SANDBOX_MEMORY_BYTES`, and `SANDBOX_PIDS_LIMIT`. The migration removes the unused internet-access flag from version 8 review configurations without changing their frozen models or prices. To return to the previous release, restore the backup.

- Practice reviews wait in the queue when their review quota has no room or their model endpoint has background calls waiting. Queued reviews no longer hold an unused provider grant. The parent review starts in the transaction that claims and leases its job. Claims prefer workspaces with fewer running reviews and requested reviews, while aging keeps old backfill eligible.

  **Operators:** Use the stopped rc.1 cutover: stop every runtime role before database migration, then start only the new release. The migration retires unused claim reservations. Do not restart older workers against the migrated database.

- The REST API now reports every error the same way. A client tells problems apart by the RFC 9457 `type`, which is an address such as `https://docs.hephaestus.build/contributor/api-error-handling#step-up-required`. The `code`, `reason`, `kind`, `reasonCode` and `error` members that named the kind of error are gone from error bodies, and the relative `/problems/…` and `urn:hephaestus:csrf` types are replaced. Members that carry data about one problem, such as `withholdingReason` and `callbackError`, stay. Workspace creation no longer accepts `ownerUserId`: the signed-in creator owns the workspace. The internal sandbox endpoints are no longer in the published API description, and the feature flags in `GET /user/features` are always present.

  **Operators:** before you upgrade, update each API client or script that reads a removed member. The migration guide names the member to read instead.

- Stored connection secrets and JWT signing keys are encrypted during the upgrade. Existing JWT signing identities and connection credentials stay the same. The server refuses plaintext secrets after the conversion.

  **Operators:** Keep the existing system encryption key and the active credential key and version. Configure any missing keys before the migration runs. Keep the prior credential key if any stored credentials still use it. Stop all database writers for the upgrade. Back up the database and the keys first.

- Operators can turn on page experience metrics to see how fast pages load and respond for signed-in readers. The setting is off by default. Turn it on with `PAGE_EXPERIENCE_METRICS=true`, or `config.pageExperienceMetrics: true` in the Helm chart. In the EU, this can require consent or a documented legal basis, so read [Page experience](https://docs.hephaestus.build/admin/legal-pages#page-experience) first.

  When it is on, the web app reports each visit's largest contentful paint, interaction to next paint, layout shift and time to first byte. The server exposes them as `web_vital_duration_seconds` and `web_vital_layout_shift_thousandths`. A report names no person, workspace or page address. [Page experience metrics](https://docs.hephaestus.build/admin/metrics#page-experience-metrics) lists the series.

- Page experience metrics now measure each page that a reader opens, not only the first page of a visit. `web_vital_duration_seconds` and `web_vital_layout_shift_thousandths` have a new `navigation` tag. It is `load` for the first page of a page load, and `route` for each page that the reader opened after it. Chromium 151 and later report route views. In other browsers, `load` covers the whole visit. Update the dashboards and alerts that read these series to group or filter by `navigation`.

  Before, INP and layout shift covered every page of a visit but named only its first page. The interactions of a reader after they returned to a tab were lost. Now the browser also sends new measurements when the reader leaves a page again. If your privacy notice uses the text from [Page experience](https://docs.hephaestus.build/admin/legal-pages#page-experience), update it to the new text.

  Each account can now send 30 reports a minute. `HEPHAESTUS_RATE_LIMIT_BROWSER_REPORTS_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_BROWSER_REPORTS_PERIOD` set the limit. `PAGE_EXPERIENCE_METRICS` is no longer in the Compose example files.

- The small Kubernetes profile bounds PostgreSQL buffers and query memory, and sets server, worker, and migration connection pools separately. A worker surge fits within the 80-connection budget with maintenance and operator reserves. The PostgreSQL process and resident backup sidecar reserve their existing memory limits, so their memory cannot exceed the request. Lower ceilings require separate loaded qualification.

  Optional chart values `postgresql.parameters` and each role's `databasePool` control the settings. The chart rejects invalid pools and an explicit database connection ceiling that cannot hold the configured roles and one worker surge.

  **Operators:** Recalculate the PostgreSQL connection budget for custom worker replicas or pool settings before upgrading. Ensure node memory has room for the full PostgreSQL and backup requests. Set the role pools and `postgresql.parameters.max_connections` together, through stopped database maintenance.

- Your Practice profile now explains itself before your first feedback. It lists what starts a review in your workspace, shows when your first review is waiting or running, and says when an admin approves feedback before it is posted. If no review can run on your work, for example after you chose No AI or when practice reviews are off, the page names the reason and the way to change it. "How to read this page" now starts closed and says who can see your feedback. The page for one piece of work links to all your feedback.
- If you are a workspace admin and a setting keeps reviews from running on your work, your Practice profile now links to where you change it: the setup summary in the workspace settings, or the review scope for work outside it. Members see the same reason without the link.
- Members and other people who signed in, and who had not answered the public activity question, are now hidden from public activity pages until they choose to show.
  This includes members from the provider roster who have not signed in yet.
  A **Show me on public activity pages** that a member turned on only in User settings counts as no answer.
  Answers that members gave in a workspace stay as they are.

  After the upgrade, public pages list fewer people and lower totals.
  Pages that search engines already indexed update when the search engines crawl them again.

  Members now see the question as a notice at the top of their workspace pages instead of a dialog.
  On **Members** in the workspace administration, the **Public activity** column shows which members have not answered the question of this workspace yet.
  The Members page does not show which way anyone chose.

- A burst of pushes and edits on the same pull request now gets one review instead of one review for each event. Events on the same work wait in a quiet window that closes 2 minutes after the newest event, and at most 10 minutes after the first. The review covers every practice that the events select. Merged, closed and a submitted pull request review still start at once.

  A push or an edit now reviews only the practices that have no current observation. Opened, ready and a review request still measure every practice that they select. While an earlier review of the same work, queued or running, still includes a practice that the newer events select, they wait until that review ends and are then decided again.

  A practice that needs the checks of a pull request (its checks source is Required or Complete) now waits until they finish. Its review shows why it was not reviewed yet, and the practice runs after the checks finish. A practice that reads the checks as Optional never waits.

  A practice whose evidence settings name a source that Hephaestus cannot read for that kind of work is no longer selected. Before, it was withheld on every review and left the review Partial. Fix its evidence settings, or take the offered catalog update, to review it again.

  The optional settings `ITEM_EVENT_LEDGER_QUIET_WINDOW` (default `2m`) and `ITEM_EVENT_LEDGER_QUIET_WINDOW_CAP` (default `10m`) set the window.

- Rate limits on sign-in and other sensitive endpoints are always shared across server replicas, because PostgreSQL is now their only store.
  `HEPHAESTUS_AUTH_RATE_LIMIT_POSTGRES_BACKED` (`hephaestus.auth.rate-limit.postgres-backed`) is gone.
  The limits and their defaults do not change.
  **Operators:** remove `HEPHAESTUS_AUTH_RATE_LIMIT_POSTGRES_BACKED` from your configuration if you set it. It no longer has any effect.

  The sign-in page takes each provider's type only from the provider an administrator configured, and no longer guesses it from the provider's address.

- The 21 API operations that 0.95.0 deprecated are removed. The web app and the browser extension already use the operations that remain. Stored teams, memberships, reviews, evidence, usage and provider records do not change. The immediate scan and the removal of a workspace member stay available. Old workspace addresses still redirect to the current one.

  **Operators:** before you upgrade, update each API client or script that calls a removed operation. The migration guide names the operation that replaces each one.

- GitHub Discussions and Projects V2 are no longer synchronized. Their stored content and activity entries are removed during upgrade. Pull requests, issues, reviews, and GitLab merge request threads continue to synchronize.

  **Operators:** Back up the database and verify a restore before upgrade. Remove the Discussions and Projects V2 sync settings and GitHub permissions and event subscriptions. Recovery of removed content requires the pre-upgrade backup. See the migration guide.

- Product feedback keeps its submission form and private admin inbox. Surveys, their email invitations and summaries, and their notification preferences are removed. Research participation still controls practice research.

  **Operators:** Export survey results with the existing admin CSV export before upgrading. The upgrade permanently deletes survey definitions, answers, declines, and invitation records. Restore a verified pre-upgrade database backup to recover them. Existing research grants remain valid for the same organization because removing survey answers narrows the existing purpose and adds no new use. New consent decisions record the revised wording.

- GitLab workspace creation is available whenever GitLab is enabled, to the people who may create workspaces. Unused switches and alternative setting names are removed: the GitLab workspace-creation and notification-access feature flags, the `webhook-server` and `worker-node` profile names, the NATS switch (the runtime role decides it), the unused GitHub metadata token, the Slack login-provider aliases, and two unused integration switches. Stored GitLab connections keep working.

  **Operators:** before you upgrade, remove the settings that this release no longer reads, and rename the Slack login settings. The migration guide lists each one.

- A practice review attempt now holds a lease of its own, not a worker's. Model calls, results and status changes of an attempt that lost its lease are refused on every worker, so a requeued or recovered review never runs twice. Workers no longer need a stable worker id for reviews.

  **Operators:** Stop all roles before the 1.0 upgrade. Apply the database migration before you start the new release. A review that was running when you stopped the previous release is recovered and runs again. Restore the verified backup to return to the previous release.

- Old webapp addresses from before 1.0 no longer redirect, so replace any bookmarks with links copied from the current pages.

  - `/landing` no longer works. Use `/`.
  - `/w/<workspace>/user/<username>` no longer works. To see a person, open them from **Workspace activity**.
  - `/w/<workspace>/user/<username>/practice-groups/<group>` no longer works. To see a practice group, open it on your **Practice profile**.
  - Old review addresses under **Practice reviews**, `…/admin/practices/reviews/review/<review>` and its `?focus=` steps, no longer work. Open the review from the **Reviews** tab.
  - `range=1y` on the **Practice reviews** overview now opens the last 30 days. Use `range=all` for all time.

  If you chose a theme before the theme followed you across workspace addresses, choose it once more. Hephaestus no longer reads that earlier choice.

  The webapp image no longer ships the development mock service worker.

### Patch Changes

- The header and sidebar now give each place one name. The account menu holds only **User settings** and **Sign out**, because **Activity** is already in the sidebar. The sidebar footer link for instance admins, the browser tab titles of its pages, and the admin guide now say **Instance administration**, and the header button for ideas and bug reports now reads **Product feedback**, so it is not confused with the practice feedback that Hephaestus gives on your work.
- Screen readers now hear exactly one current page in both Administration sidebars, in every sidebar state. When the sidebar is folded to icons, or you close a section, the section that holds that page is announced as current. In instance administration, Overview is no longer announced as current on every other page.
- Administration screens now describe reviews in plain words instead of internal runtime names.
  A review's trace shows **Timing**, and a waiting review says it waits for capacity.
  A repository scan schedule's budget now says that it covers all repositories of each scheduled check.
  AI usage groups spend **By use** and counts **Uses**. Integration pages show **Sync history** and count **Records**.
  A workspace's URL name is its **Short name**, and the practice drawer shows the practice's **Identifier**.
- The count of feedback awaiting approval beside **Practice reviews** now opens the **Overview** tab, where that feedback is listed under **Needs you**. Before, it opened the **Reviews** list, which does not show approvals. The Overview tab also has its own browser tab title.
- Practice reviews no longer remain running without a queued job if the server stops while accepting the review request.
- Release SBOMs list the npm packages that Vite identifies in the webapp JavaScript chunks, with their versions and licenses.
  The release vulnerability and license policy also checks these packages.
- Buttons no longer flicker when the area that holds them appears. A button that becomes unavailable dims at once instead of fading.
- Hephaestus now says so when a link points to a workspace that you cannot open. Before, it opened another workspace and gave no message, so you could think it was the linked one.
- The Helm chart can now send traces to an OpenTelemetry collector inside the cluster. Before, its network policy blocked that path, so `config.tracing.otlpEnabled: true` exported nothing to an in-cluster collector. Set `networkPolicy.traceCollector` to the collector's namespace and pod labels. The server, worker and webhook then reach it on the port of `config.tracing.otlpEndpoint`.

  Run the collector in the cluster. Outside the cluster, only the server and the worker reach a collector, and only on port 443. See [Exporting OpenTelemetry traces](https://docs.hephaestus.build/admin/monitoring#export-traces).

- A commit rollback now stops if it does not descend from a recorded 1.0 or later release, even when rollback is enabled. The recovery guide states which restore steps must finish before you resume the updater.
- A short network outage no longer sends you to the setup page after you completed it. You stay in the app, and its pages say what they could not load.
- The first sign-in page introduces Hephaestus by its full name, and it no longer calls Hephaestus a mentor.
- Hephaestus can now end an answer right after the observation or feedback that it cites, in the app and in Slack, and it is told not to remark on its own answer. Before, an answer could end with a remark such as "My previous answer already covered this", and an answer that ended at its citation failed.
- A conversation opens in the same place every time. When its last question and answer fit on screen, it opens at the end. Otherwise it opens at the start of that last answer. Before, the place depended on how fast the browser laid out the messages.
- A streaming answer in a conversation no longer rewrites itself in the database while Hephaestus writes it. The answer is stored once, when it ends, and the words in between reach the page and Slack without a database write. A long answer now writes about as much to the database's write-ahead log as its own size.
- In a long conversation, Hephaestus no longer summarises the conversation in the middle of an answer, unless the AI model runs out of room during that answer. The summary now happens before your next question. Before, a summary in the middle of an answer could replace the files that Hephaestus had just read. Hephaestus also says when it has not read a test or the code that a change calls, instead of describing them.
- When you ask Hephaestus whether your work still waits for a review, it says it in plain words, such as "not approved yet", and gives each date with the record it belongs to. Before, an answer could quote an internal code such as `REVIEW_REQUIRED`, talk about "readiness data" that you never see, or say "last Monday" for one record and "Sunday" for another.
- After the upgrade to 1.0, no work of the old release is left half done. A practice review that a worker had started goes back to the queue. It spends no retry and keeps the results it already admitted. A reply that Hephaestus was still writing, or that was still waiting, ends with "Hephaestus was updated before it could answer. Ask again." A reply that was being written counts only the usage it measured. A reply that the developer stopped stays stopped.
- Person erasure no longer fails for three groups of people.
  Before, the request ended as failed and kept the person's data.
  - A person with a result that did not meet a practice. Erasure now removes these results with their problems.
  - An administrator who removed a mark on another person's result. The mark stays, with a fixed removal reason.
  - An administrator who decided on another person's feedback. The decision stays, with a fixed reason and no note.

  Person erasure now also clears the login of the commit signature on the commits that the person authored or committed.
  Person exports now include that login.

  The upgrade replaces the database function that keeps feedback decisions append-only, so that it admits this redaction.
  It needs no operator action.

- Migrated reviews remain available as read-only history. Their display, delivery eligibility, and counts do not change.
- The browser extension of a pre-release, such as 1.0.0-rc.1, loads in Chrome again: its manifest carries the numeric version Chrome requires and shows the full release name.
- Keyboard focus stays visible in Windows high contrast and other forced-colors modes on links, table rows and the review trace.
- GitHub and GitLab commit backfills no longer fail with an error when a repository's address changes shortly after its last sync.
- The Feedback button in the header no longer grows and tilts when you point at it. With reduced motion turned on, the theme button swaps its icon at once instead of spinning it.
- The configuration reference now lists Helm values and the application settings that the chart delivers to each runtime role. Set deployment options in the Helm values file and the referenced Kubernetes Secret.
- The Hephaestus mark no longer floats, wobbles or blinks when a page or the Ask Hephaestus panel opens. It stays still everywhere it appears.
- Workspace admins find people they hid in one place. Workspace settings now has a **Hidden people** section with **Show again** for each person without a membership whom an admin hid. The hide dialog and the Activity capability point to it, and to **Members** and **Team setup** for members and teams. Team setup now says that it chooses what counts in workspace activity, and the Teams page says that it groups members.
- The one-host installer now ends with a plain warning and the command that backs up your encryption keys. Hephaestus cannot make these keys again: without them, sign-in stops and the stored provider secrets, AI keys and integration credentials are lost. The command copies the keys from the release Secret into a file that only you can read, and prints no key. The admin docs give the same command for every install, on the Secret custody page.
- The agent images install their packages under the same release-age and publisher-trust checks as the rest of the build. A package version published with less evidence than its earlier releases stops the build.
- **API:** item event reasons have three new values: `QUIET_WINDOW`, `REVIEW_IN_PROGRESS` and `ALREADY_CURRENT`. They appear in the item events, item trace, review request and review responses. A client that switches exhaustively over these reasons must handle them.
- Your first visit downloads less shared app code. Charts and table tools now load only with the pages that use them.
- A message that says something failed, and a message that offers Undo, now stays until you close it. A message you can close has a close button. Press Alt+T, then Tab, to reach it from the keyboard. A change to several practices at once that fails reports once, in one summary message. A message that only confirms a success still leaves after a few seconds.
- The database migration Job's log records now name the release that runs, in `service.version`, and the deployment environment, in `service.environment`, like the server, worker and webhook. Before, they named the development version `0.0.0-development` and the environment `local`. A log search by release now finds the migration of that release too.
- A worker that resumes after a pause now detects an expired model-call lease when it checks a new or retried request. It cancels that request without waiting for the periodic check.
- Agent connections to model providers no longer trust the eMudhra intermediate certificates that were revoked in October 2026.
  The agent image and the webapp build run Node.js 24.22.1, a security release.
- Instance admins can open any active workspace's administration from **Workspaces** with **Open administration**, also when they are not a member. The address of a workspace's administration opens its settings instead of an empty page. The support action in the same row is now called **View as user**, like the page it opens.
- Each page now has the title of the link that opens it. Browser tabs read **Practice setup**, **GitHub** or **GitLab**, **Instance overview** and **Your AI choice**. The practice update inbox is now **Catalog updates** everywhere: on the Practice setup button, on its own page and in a practice whose catalog update waits, which now links to it. The AI models page links to **Open Review settings**. After you connect an integration outside a workspace, **Open integrations** opens the workspace's integrations, and **Create workspace** goes **Back to app**.
- See when only part of your feedback reached the work, instead of seeing it marked as fully delivered. Admins find this feedback in a Partly delivered row beside the delivered feedback, and can filter the feedback list to it. Feedback that earlier releases marked as delivered while one of its copies failed or never posted now reads Partly delivered too.
- Person erasure now removes references that it used to leave behind.
  It clears the person as the author of practice versions and keeps the practice definitions.
  Before, the database refused that change.
  It deletes the rate-limit buckets of the person's account and keeps IP address buckets.

  The upgrade changes the database schema in two ways, with no operator action.
  It drops the unused author columns of model prices and model grants.
  It replaces the database function that guards practice versions, so that it accepts a cleared author.

  Person exports now list the practice versions that the person saved and the person's rate-limit buckets.
  They also list the workspaces that are installed on the person's own GitHub or GitLab account.
  The login of such an installation stays as the workspace's name.

  The server and each worker now remove their own Git mirrors of a repository that a workspace removes.
  They also remove all mirrors of a purged workspace.
  Before, workers kept them.
  The server kept a workspace's mirror while another workspace monitored the same repository.

- Practice reviews run on Pi 1.4. A review's tool call with malformed arguments is now refused and shown to the model, instead of running with only part of its arguments. More transient provider and gateway errors are retried. Operators need no step: the agent image changes with the release.
- The bundled PostgreSQL compresses the full-page images in its write-ahead log with lz4, so streamed answers write about a third less log. It costs a little CPU for each full-page image. If you run your own PostgreSQL, set `wal_compression = lz4` (or `zstd`) on it.
- When your Practice profile cannot load, the page keeps its title and introduction above the message, so you still know which page failed.
- Model pools support a lowest-priority class for product feedback. Its calls cannot pass queued reviews, compositions, or Heph calls. Each endpoint admits at most one product feedback call, which leaves the conversation reserve free. An active call keeps its grant until its transport closes.
- Security reports and conduct reports go to security@hephaestus.build, and the API description names that address and the project as its contact instead of a person.
- Feedback about code is now instructed to describe a quoted block as its text shows it and omit descriptions that contradict it.
- Repositories in a workspace without an active GitHub or GitLab connection are no longer scheduled for synchronization. Before, they were scheduled with placeholder credentials that could only fail.
- In Practice reviews, **Request review** asks for the review on one press, as it does on Activity. No confirmation opens first. The button says "Requesting review…" until the answer arrives, also to screen readers. When the workspace's monthly AI budget stops a review, the message now tells you where to see why and how to resume: **AI usage**.
- Review settings shows Sending feedback in the Feedback mode tab, so one place answers when feedback reaches developers. Members links its Review scope column to the review scope in Review settings.
- The worker's `sandbox.exited` log record no longer copies text from inside a review sandbox. Before, its `sandbox.stderr.tail` field could quote a tool result, a provider's error message or a review's refusal reason. Such text can hold reviewed code or a credential. The review runtime now writes only coded diagnostic lines of counts, flags and closed codes, such as `[pi-runner] tool.failed phase=review turn=1 practice=0 tool=bash reason_chars=42`. A practice is named by its position in the review, not by its name. The worker keeps a line only when every part of it is in the runtime's diagnostic vocabulary, also from an older runtime image. It counts every other line in the new field `sandbox.stderr.dropped`.

  If you ship worker logs to a log store, records written before this release can still hold such text. Apply your store's retention to them, or delete them.

- After you delete your account, Hephaestus now opens the sign-in page and shows that the deletion is scheduled. The notice says that you are signed out on all devices and that you can contact your instance operator if the request was a mistake. It stays on the page until you leave. Before, you went to the home page, and no notice stayed on screen. The Danger zone no longer says that the deletion finishes after about 48 hours, because your instance operator sets the waiting period.
- When you ask Hephaestus a question in a Slack direct message, it now says what it is doing while it works, such as "Reading your pull requests…", and removes that note when the answer arrives. Before, only the 👀 reaction showed until the whole answer was posted, which could take minutes.
- The Slack integration page now names each permission that the Slack app's token lacks and asks you to reconnect Slack. Before, a Slack app installed before Hephaestus asked for `reactions:write` showed no sign that Hephaestus was working on a question in a direct message, and the page still said **Connected**.
- A page that takes long to open now shows that it is loading. Before, the previous page stayed on screen under the new address until the new page arrived.
- Typing inside the URL slug of a new workspace no longer moves the cursor to the end. The field keeps what you type and shows the final slug, in lowercase with hyphens, when you leave it.
- Labels now match what they open. On a practice, the **Observations** tab says that it lists observations about your work. In User settings, the section links read **Connected accounts** and **Danger zone**, like the sections they lead to, and **Connect an account** on Activity opens Connected accounts. In a workspace's AI models, **Add provider** opens an **Add provider** dialog. A scan that you cancel shows **Canceling scan…** while it stops.
- Release evidence includes separate source SBOMs in Syft, SPDX and CycloneDX formats for npm dependencies, Gradle dependencies and build plugins, and GitHub Actions.
  Signed checksums protect these inventories, which label the exact release commit.
  New release manifests declare that all three files are required.
- The server package no longer contains source-use contract versions 1.0.0 to 2.0.0. Nothing loaded them since every practice moved to contract 3.0.0, and stored history keeps its version names. No operator action.
- A streaming answer in Ask Hephaestus fades in paragraph by paragraph instead of word by word, so long answers stay smooth on slower devices. With reduced motion, the words appear at once.
- Conversations write much less to the database while an answer streams. New conversations, replies and their entries take ids in the order they are made, so the database adds each one to the end of its indexes. Existing ids keep working.
- The server image no longer ships the unused Jakarta REST API library.
- A worker that starts while the sandbox quota is full, for example during a rolling update, now waits for room for its isolation probe and stays not ready. It no longer exits and restarts. A probe that runs and fails still stops the worker.

## 0.95.1

### Patch Changes

- Model endpoint capacity recovers when a worker stops renewing its call permits. Expired calls keep their provider rate charges, and an expired owner cannot renew the old grant or charge a retry. Administrators can edit or delete the pool after its leases, rate window, and cooldown have ended.

  Lease recovery cannot confirm closure of a suspended worker’s provider connections. Those connections can exceed the pool limit until they close.

- Bundled PostgreSQL and its backup containers now reserve their full existing memory limits. The scheduler accounts for their maximum memory before admitting more work. CPU can still burst, and database settings and connection pools stay the same.

  The PostgreSQL Pod restarts once on upgrade to apply the new request. The default database request rises from 512 MiB to 2 GiB. Dev and preview requests rise from 256 MiB to their existing 1 GiB limits. With backups enabled, the resident backup container and each backup, stanza, or restore Job request 512 MiB instead of 128 MiB.

- Publish numbered release candidates without changing the stable image aliases or GitHub's latest release. Promote a qualified candidate to a stable release with the same signed image digests and stable chart metadata.

  The images keep their candidate build metadata.

- Practice feedback on GitHub and GitLab now identifies itself as AI-generated. Summaries and line notes include links to answer or disagree in Hephaestus and to change comment settings.
- A reload during a session refresh no longer signs you out, and neither does a renewal that arrives after another tab or workspace address already renewed the session. A stalled renewal in another tab no longer blocks your renewal. Signing out also ends the session when another tab has just used its refreshed cookie.

  After a rollback, stale browser tokens can stay live for up to the configured access-token lifetime (24 hours by default).

- Release channels can now apply a verified signed Helm chart. The installed reconciler checks the chart digest, source, and image pins before it applies the release. It can adopt the next release's tooling after the Compose files are removed. An interrupted tooling update resumes on the next tick.

  For a major upgrade, stop the writers with the source chart first. The reconciler starts the target server with workers stopped and does not roll back a failed migration. Follow the stopped upgrade and database recovery procedures.

  **Operators:** before promoting 1.0, install the verified 0.95.1 reconciler and its units from `deploy/reconcile/`. Follow [Pull-based deployment](https://docs.hephaestus.build/admin/pull-based-deployment#follow-a-channel-with-the-chart) for the one-time tooling update.

## 0.95.0

### Minor Changes

- Practices across the workspace now offers Last 7 days beside Last 30 days, Last 90 days and All time.
- The review, result, problem, feedback, practice and work sheets of Practice reviews now part their sections with a thin line. Admins can fold every section by its heading, and the choice is remembered. Section headings take the size of the practice pages' sections.
- Protect admin access with passkeys. Workspace owners can require passkeys for their admins and owners. Instance policy takes precedence over workspace and personal choices.

  **Operators:** Production instance administration now requires passkeys by default. Before upgrade, read the passkey enrollment and recovery procedure. Configure the trusted browser origin if it differs from the instance URL. You can explicitly select optional instance-admin protection through `HEPHAESTUS_AUTH_PASSKEYS_INSTANCE_ADMIN_REQUIRED=false`.

- New and changed alert rules. Load the new rule file from this release to use them.

  - New alerts: no available webhook receiver, an unavailable receiver replica, a high share of GitHub redelivery requests, and review failures by cause (sandbox, unreachable server or model provider, preparation, lost workers).
  - The webhook receiver alerts select the `<release>-webhook` Deployment by its chart labels. kube-state-metrics must export them: allow `deployments=[app.kubernetes.io/name,app.kubernetes.io/component]` with `--metric-labels-allowlist`. Without it, these alerts never fire.
  - `agent_job_infra_retry_requeued_total` has a new `cause` label, and `webhook_publish_total` a new `stream` label.
  - The WAL archive alert also fires when the server cannot read the archiver.
  - Agent-job failure alerts fire at three failures in one hour, so a small instance alerts too.
  - The PostgreSQL volume warning covers 5 % to 15 % free space and no longer fires beside the critical alert.

- The conversation area is now **Ask Hephaestus**, and answers in the app and Slack come from Hephaestus. Replies carry an AI badge. Links in Slack messages, weekly digest emails and bookmarks still open your conversation.

  **Operators:** to update the Slack agent description, paste it again from the Slack app manifest template.

- The broker's client port is now published on the host's loopback address only, and the `NATS_BIND_HOST` setting is gone. Stacks on the same host, such as preview environments, keep connecting over the shared Docker network. **Operators:** if you set `NATS_BIND_HOST` so that another host could reach the broker, that host can no longer connect. Remove the setting from your environment file.
- The one-host Kubernetes platform now issues and renews the client certificate that PostgreSQL backup Jobs need. The chart reads it from `postgresql.backup.clientTlsSecret`, separately from the database server certificate. The one-host values select `hephaestus-postgresql-backup-tls`. Configure the off-host repository and backup credentials before you enable backups.
- The released Helm chart now names the release's images by digest, and the release signs the chart in the registry. To install or upgrade on Kubernetes, verify the chart digest with `cosign verify` (Cosign 3.1 or later), pull the chart by that digest, and run `helm upgrade --install` with a profile and your own values. You no longer need Node.js, a checkout of the repository, or a prepared values file.
- The Kubernetes restore procedure now starts PostgreSQL alone so you can lock down a restored clone before migrations or application roles start. Set `migration.enabled=false` and all application replica counts to zero for this phase. The verified chart contains the lockdown SQL. **Operators:** update custom restore scripts that read `docker/self-host/restore-clone-lockdown.sql` to use `deploy/chart/hephaestus/files/restore-clone-lockdown.sql`, or the `files` directory of the verified release chart. Keep external destinations denied until the isolated restore checks pass.
- The Helm chart can now serve workspace subdomains with `workspaceSubdomains.enabled`. The base domain is the installation's `host`. Sign-in and the API stay on the apex. Workspace links redirect to the workspace host, with their path and query intact.

  Prepare wildcard DNS and a DNS-01 certificate before you enable the setting. On one host, `k3s-install.sh --workspace-subdomains --dns01-issuer <issuer>` selects your DNS-01 issuer. Set the chart value back to `false` to return to workspace paths on the apex.

- Practice reviews of GitHub pull requests can now read the single check runs and commit statuses of the reviewed commit. A practice can also review a pull request again when its checks have finished, with the new **Checks finished** event: when every check GitHub had listed has ended. A re-run on the same push starts a new review when its checks finish again, even if the results match. A check run that has not finished yet never counts as passed or failed, and when Hephaestus has not read the check runs, a practice reports that it could not determine them instead of reporting missing checks. Checks that wait for a maintainer to approve them, as on a pull request from a fork, count as not finished, and Hephaestus's own check run is never counted as one of the pull request's checks. GitLab pipelines are not read yet.
- Practice reviews can select CI evidence separately from pull request details. Checks and merge status now have their own source. Review decisions belong to the review discussion source.

  **Operators:** Before reviews resume after the upgrade, update custom scripts and criteria that read these fields from `metadata.json`. Read CI fields from `checks.json` and the aggregate review decision from `review_threads.json`. The upgrade moves current practice definitions and catalog comparison bases to source contract 3.0.0. It preserves custom criteria, scripts, and historical versions.

  Queued reviews and unfinished scans without results continue with upgraded source pins. Work with existing results or staged output stops with the recorded reason `CONTRACT_CHANGED`. **Operators:** request the remaining reviews or scans again after the upgrade. Existing results and historical references stay unchanged. Adopted catalog scripts keep the existing `mergeLead` API.

- The Docker Compose deployment is deprecated. From 1.0.0, the Helm chart is the only supported deployment, on a Kubernetes cluster or on one host with k3s. Compose stays supported for the rest of the 0.x releases. Move your install to the chart before you upgrade to 1.0.0. A migration guide for the move follows before 1.0.0. This notice needs no action now. [Supported deployment](https://docs.hephaestus.build/admin/compatibility-policy#supported-deployment) has the details.
- Instance admins can export consented practice-review metadata for research after a fresh passkey check. Each dataset uses new participant keys and records its permitted use period. Removal and closure records help admins track withdrawn consent and downstream deletion. Exports exclude source content, private notes and model transcripts.
- Database migrations now run once per release, before the new application starts, so an upgrade is one rollout. The bundled Compose stacks run a one-shot `database-migration` service, and the server and worker wait for it instead of migrating at start. A killed migration run no longer leaves a lock that blocks the next run. **Operators:** if you start the application image outside the bundled Compose stacks, run it once per release with `SPRING_PROFILES_ACTIVE=prod,migrate` and the database settings before you start the new roles.
- Practices across the workspace again compares developers' standings, with your marker, time ranges and typical ranges. Earlier assessments remain visible and are marked when their criterion version is unknown. Requested reviews and reviews of past work keep a valid standing when they return no verdict. Turning feedback off stops delivery and keeps standing.

  **Operators:** The practice comparison API responses change. Update clients that consume `/practices/workspace-overview` or `/practices/tiles` with this release.

- The worker now writes a review's feedback after the review sandbox ends, with the same model and budget, and the sandbox slot is free for the next review while it writes. A review whose results were admitted never fails because of its feedback. Feedback that cannot be written is withheld with the most specific reason, such as **No AI** or **Evidence not permitted**, or as **Not composed** when the time or budget runs out. A provider outage or an unexpected failure instead hands the review to a new attempt, which starts no sandbox and writes only the feedback that is still open. The new `agent.job.composition.stopped` metric counts each cause. The new optional setting `PRACTICE_REVIEW_COMPOSITION_TIMEOUT` (default 10 minutes) bounds this step, so a review can take up to that much longer than its configured timeout, and never longer than the stale-job sweep allows. The new optional setting `AGENT_MAX_CONCURRENT_COMPOSITIONS` (default 16) bounds how many reviews one worker runs at once, including those that only write feedback. API clients can now receive the new `NOT_COMPOSED` stop reason on feedback, its copies and its checks.
- On the Practice reviews overview, Queue, What the reviews did, Delivery and Practices can now be folded. Each choice is kept in this browser.
- GitHub events that the webhook receiver could not accept, for example while the message broker was slow or restarting, are now redelivered automatically. Every 10 minutes the server reads deliveries of the past two hours and asks GitHub for up to five redeliveries on the [documented schedule](https://docs.hephaestus.build/admin/webhook-ingestion-operations#failed-github-deliveries). The new `github.webhook.unrecovered` metric counts GitHub events that failed every attempt, and the example alert rules include it.
- Workspace admins can now change which GitLab projects a workspace follows after setup. Under **Integrations → GitLab → Projects to follow**, choose all projects in the group or only the projects already listed. Changing to all projects asks for confirmation first, and stopped projects stay stopped. Neither choice removes synced work or changes group membership. Each change is recorded in the connection's audit history.
- Stopping a GitLab project now keeps the work Hephaestus already synced from it. The project appears under **Integrations → GitLab → Stopped projects**, stays out of later syncs, and comes back when you add its current path again. To remove the kept work, select **Remove synced work** there while the connection is active. The project on GitLab does not change, and practice reviews, feedback, and conversations keep their usual retention. Each removal is recorded in the connection's audit history.
- When you create a GitLab workspace, you can now choose which projects it monitors: all projects of the group, including ones added later, or only the projects you select. Search and page through the group's projects to choose them. The choice covers project content such as merge requests and issues; workspace members and teams still come from the whole group.
- One long Hephaestus answer no longer keeps every other question waiting. An answer stops after five minutes or 40 model calls. In Slack, a question that has not started after 10 seconds gets a short notice instead of silence. When Hephaestus cannot open its files for a reply, it says what it could not check instead of trying again and again.

  The Hephaestus timeout of a model assignment now accepts at most 300 seconds. A stored Hephaestus timeout above 300 seconds acts as 300 without any change, and a request that sets a longer one is refused.

- Hephaestus now keeps one conversation with you in each workspace. The Ask Hephaestus page and panel show all of it, with a Slack marker on the messages written in Slack. Your Slack direct message shows what you asked there and Hephaestus's answers. You can reply to any message in a thread.

  Hephaestus answers where you asked. A question from the app gets its answer only in the app. You can send another message while Hephaestus answers and delete your own messages. You stop an answer in the app, also an answer that Hephaestus writes in Slack. You rate an answer as **Helpful** or **Not helpful**, also in a Slack thread. **New chat**, the chat history list and editing a sent message are gone. The upgrade deletes earlier Hephaestus chat history.

  Hephaestus can point to a result or a problem in your work, and it can show you feedback that a review prepared for your conversation. That feedback counts as delivered only when Hephaestus shows it in an answer that you can see. Hephaestus does not post an answer to Slack a second time. If an answer does not fully reach Slack, the app shows "Not fully delivered to Slack. The full answer is here."

  Hephaestus can now read the code of the repositories that your workspace monitors, with their history and changes. It reads them at a branch, a commit, a pull request or a merge request. It can search the files and compare two versions, and it names the commit that it read. Hephaestus only reads: it cannot run, build or change your code.

  **Operators:** Stop every role before you upgrade. The upgrade drops the Hephaestus chat tables and deletes earlier Hephaestus chat history. Back up the database and keep the release lock of the previous release for a restore. Update the Slack app from the manifest template, reinstall it, and select **Reconnect Slack** in each workspace that uses it. Rename `HEPHAESTUS_RATE_LIMIT_MENTOR_CHAT_*` to `HEPHAESTUS_RATE_LIMIT_MENTOR_TURNS_*`. Remove the Traefik sticky-cookie labels and the removed `hephaestus.mentor.*` settings. The **Internet access** switch of the conversation model assignment is removed, and Hephaestus has no internet access. If you pin a custom agent image, rebuild it from the matching release source. Each worker starts one Hephaestus host container, and the recommended single host has 24 GB of memory. Hephaestus reads your work and code in a short-lived sandbox on the worker, with no network and no credentials. With the Docker sandbox runtime, each worker keeps 2 empty sandboxes ready and starts one for each running answer, with 1 CPU and 1 GiB of memory each. With Kubernetes, use the chart's [sandbox sizes](https://docs.hephaestus.build/admin/sandboxes#sandbox-sizes). Hephaestus reads code only where Git mirrors are enabled. Hephaestus refuses a model with a context window below 32,768 tokens or an output limit below 4,096 tokens. Preview operators must recreate existing preview environments before they use this release. The migration guide lists the removed settings, the new settings and the changed metrics.

- Hephaestus now knows more about your work. It can read what you did in the last 14 days, with dates: the pull requests and issues you opened, merged or closed, the reviews and comments you wrote, and your commits. For your own pull requests it sees the requested reviewers, labels, commits and changed files. For issues you opened or that are assigned to you, it sees the description, the comments and related issues. It can also show your standing in each practice, as your Practice profile shows it, and it links the team documents it quotes. Hephaestus knows your handle in each connected system and today's date in your time zone, so questions such as "what did I do last week?" get answers about the right days. Hephaestus keeps reviews by Hephaestus apart from reviews by people, says when it cannot see something, and never reads repositories that your team hides from contributions. Hephaestus reads only from the GitHub or GitLab instance your workspace is connected to.
- When Hephaestus is answering as many questions as it can at once, a question that waits now says so in the app and in Slack. The server learns that number from the new optional `HEPHAESTUS_MENTOR_TURN_CAPACITY`. The Helm chart sets it from `worker.replicas` and `worker.conversationTurns`. Without the chart, set it on the server to the conversation turns that all your workers run at once. If it is not set, a waiting question does not say why it waits.
- While Hephaestus works on an answer, it now says what it is reading, for example "Reading your practice feedback…". Hephaestus answers about your work only from what it read in that answer, and it fails an answer that holds no words instead of showing you an empty one.

  If Hephaestus shows no text for a long time and then the whole answer at once, a proxy in front of the model buffers its stream. The AI providers guide says how to turn that buffering off.

- Hephaestus can add a weekly digest to your Hephaestus conversation. Turn it on in **User settings**. Each Monday from 09:00 in your time zone, Hephaestus adds a digest of the week before to your conversation in each workspace where Hephaestus can answer you. It lists the practice feedback that reached you on your work or in your Hephaestus conversation, and what changed on your Practice profile. It also counts the new feedback that waits for you on your Practice profile. Quiet weeks send nothing.

  A short note in Slack tells you that the digest is ready. Without a connected Slack account, you get an email instead. If Hephaestus cannot reach you either way, the digest is only in your conversation. The note contains no feedback. Reply in the digest's thread to go through it with Hephaestus. The setting **Comments and Slack reminders** is now **Comments on your work**, and the Slack reminder about prepared feedback is gone.

- A practice script can no longer report Met or Does not apply on coverage that it typed itself. Hephaestus now measures what the script read, so a script that ignored a failed read, or quoted a source without reading it, gets no Met.

  **Operators:** a custom practice script that returns a result with `coverage` now stops as an invalid result. Remove `coverage` from the result. Scripts that return what `ctx.review` returned need no change.

- The multi-file Compose stack now takes the Let's Encrypt contact from `ACME_EMAIL`, as the single-host stack does, instead of a fixed address. **Operators:** if you run the multi-file stack, set `ACME_EMAIL` in the proxy stack's environment before you upgrade.
- One-host installs verify effective kubelet reservations and allocatable memory before upgrading the application. Hard eviction thresholds, log rotation, image garbage collection, and bounded host journals now have explicit policies. Soft eviction stays disabled until stateful-service request sizing is qualified. The optional `--verify-kubelet` flag repeats the read-only cluster checks.

  **Operators:** Disable host swap and its boot configuration before running the installer. An effective policy or allocatable mismatch stops the upgrade until the kubelet configuration is corrected. Hosts outside Ubuntu 24.04 with the 6.8 GA kernel require the explicit `--allow-unqualified-host` qualification override. This override retains resource-policy checks.

- The Helm chart now requires Kubernetes 1.35 or later, the oldest minor version that the Kubernetes project still maintains. Upgrade a cluster at 1.34 or older before you install or upgrade Hephaestus.
- You can install Hephaestus on Kubernetes with its Helm chart.
  Workers run practice reviews and conversation turns in sandboxes on the cluster.
  The single-node profile enables them. The install guide shows how to name the sandbox namespace and Kubernetes API endpoint.

  The small profile starts the new worker before the old worker drains. The server pauses while its replacement starts.
  Each worker checks isolation at startup and every 15 minutes.

  When `migration.enabled=true` and the release is not restoring, the chart runs the database migration once per revision in a Job.
  The 0.95.0 schema upgrade requires every old runtime role to stop first, as the migration guide describes.
  A failed schema migration needs the documented recovery procedure. An image rollback cannot undo it.

  The chart can back up bundled PostgreSQL to an S3-compatible bucket with pgBackRest.
  Kubernetes 1.35 or later, a network plugin that enforces NetworkPolicy and a Gateway API controller are required.
  Each release publishes the signed chart beside its images.

  To move an existing Compose installation, use [Move from Compose to the Helm chart](https://docs.hephaestus.build/admin/compose-to-kubernetes).
  Upgrade Compose to 0.95.0 first, then keep that version during the move.

- The webapp image no longer bundles a legal profile, so `/imprint` and `/privacy` show your own pages from `/legal-overrides/`, or the built-in "not configured" placeholder. On the Helm chart, the new value `webapp.legalOverrides` mounts your pages from a ConfigMap.

  **Operators:** `LEGAL_PROFILE` is no longer read, and the chart refuses `webapp.legalProfile`. Before you upgrade, remove `webapp.legalProfile` from your Helm values. If you used a legal profile, put your imprint and privacy Markdown files in a ConfigMap and name it in `webapp.legalOverrides`, as the legal pages guide describes.

- Models that share provider capacity can now share one call pool across workers and workspaces. Reserve capacity for conversations, serve background work fairly, and set shared request and token rates. Reviews wait for admission before they start a sandbox. Cancellation keeps capacity counted until the model connection closes.

  The optional `AGENT_MAX_ACTIVE_COMPOSITIONS` setting bounds loaded compositions per worker and defaults to 4. `AGENT_MAX_CONCURRENT_COMPOSITIONS` continues to bound all review attempts.

  Queued review claims take part in fair scheduling before a sandbox starts. Unused first-call reservations recover when a worker stops renewing them. Active calls retain their fenced permits until their transport closes, including cancellation after JSON response headers.

  A new review cannot hide the claim that owns the pool's next turn. A first call to another pool releases only its unused primary reservation before it waits.
  Refunds for unused reservations preserve scheduling order, so an older composition retains its turn.

  Queued calls keep their scheduling position while they wait for local admission. Completed JSON answers retain their usage charge if capacity is revoked before settlement. Exhausted retries record withheld feedback without waiting for a composition slot.

  Changing a busy call pool returns a conflict with the `llm-call-pool-in-use` problem type and a message that explains when to retry.

- Instance and workspace admins can connect Anthropic through its Messages API. Reviews, practice scripts, feedback composition, and conversations use the native protocol. Reviews reuse stable prompt layers with a five-minute cache lifetime. Cache reads and writes appear in usage with Anthropic's separate token counts.

  Model tool choice follows a capability test instead of the model name. Untested models choose when to call tools. In each admin console, edit a saved OpenAI-protocol chat model and select **Test tool choice** to test its endpoint. The test sends two short requests that the provider may charge for. An inconclusive test keeps the previous result. Anthropic sessions always let the model choose, so a repair keeps the same cache prefix.

  Native feedback composition uses the provider’s thinking and sampling defaults. The review runner uses its SDK’s native model metadata. An unrecognized native model alias also keeps the provider defaults for those options.

  **API clients:** Instance and workspace AI connection responses can now return `anthropic-messages` in `apiProtocol`. Update generated clients or response validation that uses a fixed protocol enum before using Anthropic connections.

- A practice review no longer spends a retry for a reason that is not its own. When a worker's drain stops it, for example during an upgrade, it runs again on another worker without spending a retry; after 3 drains, the next one cancels it. On Kubernetes, a review whose Pod the sandbox quota refuses waits in the queue instead of failing after two minutes. Queued reviews end with "Hephaestus had no room to run this review in time." only when they have waited for an hour while the quota had no room for one and no review ran, for example because Hephaestus's sandboxes held it; waiting behind running reviews never ends a review. A quota smaller than one review sandbox cancels the queued reviews at once with "The sandbox quota is smaller than one review sandbox." A scan ends with the same reason instead of queueing its next file. The metrics `agent_job_drained_total`, `sandbox_start_failures_total` and `sandbox_review_starved_seconds` show these. The worker needs `get` and `list` on `events` and `resourcequotas` in the sandbox namespace, which the chart's Role grants; a Role of your own needs them too. API clients can now receive the new `NO_SANDBOX_ROOM` stop reason on reviews and scans; a client that maps stop reasons must accept it. The upgrade to 0.95.0 stops every runtime role before migration, as the migration guide requires.
- You can install Hephaestus on one Linux host with one command. Each release publishes a signed `k3s-install.sh` and the files it installs. The installer checks the host first: the host name must reach this host on port 80, ports 80 and 443 must be free, the host needs 4 CPUs and 32 GiB of memory, or 16 GiB with the planned-outage profile for small hosts, and NTP must keep the clock in sync. Then it installs a pinned k3s, Traefik and cert-manager, gets a `Let's Encrypt` certificate, issues and renews the PostgreSQL certificates, verifies the signed release chart, and installs it with reviews turned on. Run it again to repair or upgrade the host: it keeps every key of the release Secret and generates only the missing ones. If your model endpoint is served by the same cluster's Gateway, the new chart value `networkPolicy.workerGatewayPorts` lets the worker reach it.
- 0.95.0 is the last 0.x release and the required source for 1.0.

  The worker hub, its `POST /api/workers/exchange` and WebSocket `/api/workers/connect` endpoints, and its control and token settings are already removed in 0.95.0.
  Apply **Workers no longer connect to the server** in [this release's migration guide](https://github.com/hephaestus-build/Hephaestus/blob/main/MIGRATION.md) now.
  Workers use the database for coordination.

  1.0 supports the Helm chart on Kubernetes, including one host with k3s.
  The following settings, values and interfaces are deprecated for removal in 1.0.
  This notice does not remove them from 0.95.

  **Operators:** first upgrade to 0.95 on Compose, then move to the chart at the same version.
  Before 1.0, remove the settings below from your deployment and update callers of the affected interfaces.
  Stop every old runtime role before the 1.0 migration.
  Keep a verified PostgreSQL and JetStream backup, the encryption keys and the signed 0.95 release lock.
  An image rollback cannot undo that migration.

  - **Compose self-hosting and Docker sandboxes:** the self-host Compose bundle, its host backup timers, the Compose reconciler path and `HEPHAESTUS_STACKS` go.
    Compose remains for local development infrastructure only.
    The `docker` value of `HEPHAESTUS_SANDBOX_RUNTIME` (`hephaestus.sandbox.runtime`) goes. Use the chart's Kubernetes sandbox runtime.
    Remove `SANDBOX_MEMORY_BYTES` (`hephaestus.sandbox.default-resource-limits.memory-bytes`), `DOCKER_GROUP_ID`, `SANDBOX_DOCKER_HOST`, `SANDBOX_DOCKER_TLS_VERIFY`, `SANDBOX_DOCKER_CERT_PATH`, `SANDBOX_DOCKER_OWNER` and `SANDBOX_DOCKER_CONTAINER_RUNTIME`.
    The `SANDBOX_DOCKER_*` properties are `hephaestus.sandbox.docker.host`, `.tls-verify`, `.cert-path`, `.owner` and `.container-runtime`.
    The already rejected names `SANDBOX_TLS_VERIFY`, `SANDBOX_CONTAINER_RUNTIME`, `hephaestus.sandbox.docker-host`, `hephaestus.sandbox.tls-verify`, `hephaestus.sandbox.cert-path`, `hephaestus.sandbox.container-runtime`, `hephaestus.sandbox.app-server-container-id` and `hephaestus.mentor.docker-cli` have no replacement in 1.0.
  - **Runtime roles:** the Spring profile aliases `webhook-server` and `worker-node` go. Use `prod,webhook` and `prod,worker`.
    Remove `NATS_ENABLED` (`hephaestus.sync.nats.enabled`): the runtime role selects whether it uses NATS.
  - **Capacity:** `HEPHAESTUS_WORKER_CAPACITY_MENTOR_MAX` (`hephaestus.worker.capacity.mentor-max`) moves to the conversation runtime in 1.0.
    `HEPHAESTUS_WORKER_CAPACITY_REVIEW_MAX` (`hephaestus.worker.capacity.review-max`) moves with review orchestration.
    The Compose aliases `HEPHAESTUS_WORKER_MENTOR_MAX` and `HEPHAESTUS_WORKER_REVIEW_MAX` go with Compose.
    Use the capacity values of the target chart. The 1.0 migration notes name their final replacements.
    The chart already refuses `worker.sandbox.quota.pods`, `worker.sandbox.quota.cpu` and `worker.sandbox.quota.memory` in 0.95.
    Quotas follow `worker.replicas`, `worker.reviews` and `worker.conversationTurns`.
  - **Integration switches:** remove `HEPHAESTUS_SYNC_INCREMENTAL_ENABLED` (`hephaestus.integration.github.sync.incremental-sync-enabled`): synchronization is incremental.
    Remove `GITLAB_WORKSPACE_CREATION` and `HEPHAESTUS_FEATURES_FLAGS_GITLAB_WORKSPACE_CREATION` (`hephaestus.features.flags.gitlab-workspace-creation`, chart `config.gitlab.workspaceCreation`): GitLab workspace creation follows `hephaestus.integration.gitlab.enabled`.
    Remove the unused `hephaestus.integration.github.meta.auth-token` setting and its environment forms `GH_AUTH_TOKEN` and `HEPHAESTUS_INTEGRATION_GITHUB_META_AUTH_TOKEN`.
    Contributor lookup uses `hephaestus.contributors.github.auth-token`.
  - **GitLab hooks:** the shared `POST /webhooks/gitlab` endpoint goes.
    Re-register each operator-created hook through its workspace connection, then remove the shared hook.
    GitHub, Slack and Outline hooks keep their connection-specific registration procedures.
  - **Model requests:** `reasoningEffort` on model creation, update and model responses, and `clearReasoningEffort` on model updates, go.
    This includes the instance model requests at `/admin/llm/models/{id}` and the workspace model requests at `/workspaces/{workspaceSlug}/llm/models/{id}`.
    It also includes model creation at `POST /admin/llm/connections/{connectionId}/models` and `POST /workspaces/{workspaceSlug}/llm/connections/{connectionId}/models`.
    Set reasoning effort on each model assignment instead. One model can then have different effort for each purpose.
  - **Other API fields and feature values:** `ownerUserId` on workspace creation and the unused `NOTIFICATION_ACCESS` feature value go.
    The authenticated creator owns the workspace. Remove the ignored owner field and callers' checks for that feature value.
  - **Earlier UI addresses:** `/landing`, `/w/:slug/user/:username`, the earlier `practice-groups/:groupSlug` person pages, and the old administration review URLs go.
    Replace bookmarks with links copied from the current UI.
    The old review filter `range=1y` goes. Use `range=all`.
    Links in feedback already posted to reviewed work remain supported.

  The [upgrade guide](https://docs.hephaestus.build/admin/upgrade-to-1-0) and the 1.0 migration notes give the stopped upgrade procedure.
  0.95 retains the older database baseline path. 1.0 accepts an existing database only after it has run 0.95.0.

  The following public operations are also deprecated for removal in 1.0.
  Update automation that calls them before the upgrade.
  The current UI uses the retained list, review-detail and trace operations instead.
  These removals do not delete stored teams, membership, reviews, evidence, usage or provider records.
  The immediate scan action and the membership-removal action remain available.

  | Operation                   | Request, relative to the API base URL                                                   |
  | --------------------------- | --------------------------------------------------------------------------------------- |
  | `renameSlug`                | `PATCH /workspaces/{workspaceSlug}/slug`                                                |
  | `getTeamSettings`           | `GET /workspaces/{workspaceSlug}/teams/{teamId}/settings`                               |
  | `updateTeamSettings`        | `PATCH /workspaces/{workspaceSlug}/teams/{teamId}/settings`                             |
  | `getLabelFilters`           | `GET /workspaces/{workspaceSlug}/teams/{teamId}/settings/label-filters`                 |
  | `addLabelFilter`            | `POST /workspaces/{workspaceSlug}/teams/{teamId}/settings/label-filters/{labelId}`      |
  | `removeLabelFilter`         | `DELETE /workspaces/{workspaceSlug}/teams/{teamId}/settings/label-filters/{labelId}`    |
  | `getRepositorySettings`     | `GET /workspaces/{workspaceSlug}/teams/{teamId}/settings/repositories/{repositoryId}`   |
  | `updateRepositorySettings`  | `PATCH /workspaces/{workspaceSlug}/teams/{teamId}/settings/repositories/{repositoryId}` |
  | `getMembership`             | `GET /workspaces/{workspaceSlug}/members/{accountId}`                                   |
  | `reorderPractices`          | `PATCH /workspaces/{workspaceSlug}/practices/reorder`                                   |
  | `getReviewBatch`            | `GET /workspaces/{workspaceSlug}/practices/review-batches/{batchId}`                    |
  | `getReviewEvidenceOutcomes` | `GET /workspaces/{workspaceSlug}/practices/reviews/evidence-outcomes`                   |
  | `getReviewUsage`            | `GET /workspaces/{workspaceSlug}/practices/reviews/{reviewId}/usage`                    |
  | `listItemEvents`            | `GET /workspaces/{workspaceSlug}/practices/items/{itemId}/events`                       |
  | `listReviewPracticeScripts` | `GET /workspaces/{workspaceSlug}/practices/reviews/{reviewId}/practice-scripts`         |
  | `getReviewItem`             | `GET /workspaces/{workspaceSlug}/practices/items/{itemId}`                              |
  | `getOutlineCollection`      | `GET /workspaces/{workspaceSlug}/outline/collections/{collectionId}`                    |
  | `adminGetLlmConnection`     | `GET /admin/llm/connections/{id}`                                                       |
  | `adminGetLlmModel`          | `GET /admin/llm/models/{id}`                                                            |
  | `workspaceGetLlmConnection` | `GET /workspaces/{workspaceSlug}/llm/connections/{id}`                                  |
  | `workspaceGetLlmModel`      | `GET /workspaces/{workspaceSlug}/llm/models/{id}`                                       |

  ### Rename conversation interfaces at the 1.0 upgrade

  In 1.0, conversation settings, environment variables, metrics and API paths use `conversation`. Update settings and API callers at the 1.0 upgrade. The old names have no aliases. Update dashboard and alert queries too.

  ### Settings and environment variables

  | Removed in 1.0                                                                                     | Replacement                                                                                                    |
  | -------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
  | `hephaestus.mentor.turn.capacity` / `HEPHAESTUS_MENTOR_TURN_CAPACITY`                              | `hephaestus.conversation.turn.capacity` / `HEPHAESTUS_CONVERSATION_TURN_CAPACITY`                              |
  | `hephaestus.mentor.turn.lease`                                                                     | `hephaestus.conversation.turn.lease`                                                                           |
  | `hephaestus.mentor.turn.lease-reaper-delay`                                                        | `hephaestus.conversation.turn.lease-reaper-delay`                                                              |
  | `hephaestus.mentor.turn.max-follow-ups`                                                            | `hephaestus.conversation.turn.max-follow-ups`                                                                  |
  | `hephaestus.mentor.turn.model-first-byte-timeout`                                                  | `hephaestus.conversation.turn.model-first-byte-timeout`                                                        |
  | `hephaestus.mentor.turn.model-idle-timeout`                                                        | `hephaestus.conversation.turn.model-idle-timeout`                                                              |
  | `hephaestus.mentor.agent.max-prompt-chars`                                                         | `hephaestus.conversation.agent.max-prompt-chars`                                                               |
  | `hephaestus.mentor.slack.projector.enabled`                                                        | `hephaestus.conversation.slack.projector.enabled`                                                              |
  | `hephaestus.auth.rate-limit.mentor-turns.capacity` / `HEPHAESTUS_RATE_LIMIT_MENTOR_TURNS_CAPACITY` | `hephaestus.auth.rate-limit.conversation-turns.capacity` / `HEPHAESTUS_RATE_LIMIT_CONVERSATION_TURNS_CAPACITY` |
  | `hephaestus.auth.rate-limit.mentor-turns.period` / `HEPHAESTUS_RATE_LIMIT_MENTOR_TURNS_PERIOD`     | `hephaestus.auth.rate-limit.conversation-turns.period` / `HEPHAESTUS_RATE_LIMIT_CONVERSATION_TURNS_PERIOD`     |
  | `hephaestus.worker.capacity.mentor-max` / `HEPHAESTUS_WORKER_CAPACITY_MENTOR_MAX`                  | Use the conversation-loop capacity setting named in the 1.0 upgrade guide.                                     |
  | `HEPHAESTUS_WORKER_MENTOR_MAX`                                                                     | Remove this Compose input when you move to the chart.                                                          |

  The 0.95 chart uses `worker.conversationTurns` for its conversation capacity.

  ### Metrics and spans

  Replace `mentor.` with `conversation.` in these metric names:

  - `mentor.turn.completed`
  - `mentor.turn.cost`
  - `mentor.turn.duration`
  - `mentor.turn.first_token`
  - `mentor.turn.started`
  - `mentor.turn.retried`
  - `mentor.turn.queued`
  - `mentor.turn.queue_wait`
  - `mentor.turn.lease_reaper.failure`
  - `mentor.turn.claim.failure`
  - `mentor.live.streams`

  Also rename `llm.proxy.usage.mentor.failure` and `llm.proxy.usage.mentor.superseded` to `llm.proxy.usage.conversation.failure` and `llm.proxy.usage.conversation.superseded`. Change `surface=mentor` to `surface=conversation`. Replace `heph.turn.*` span/event names, including `heph.turn.tool_call`, with `conversation.turn.*`.

  In `notification.email.delivery`, the `kind` tag changes from `mentor_digest` to `weekly_digest` in 1.0.
  In the auth rate-limit blocked metric, the `bucket` tag changes from `mentor-turns` to `conversation-turns` in 1.0.

  `mentor.host.ready`, `mentor.host.turns.active` and `heph.host.id` leave with the old host.
  Remove queries that use them. Use the replacement instrumentation documented for the conversation runtime.

  ### HTTP paths

  All paths below are relative to `/workspaces/{workspaceSlug}`. Keep the existing HTTP verbs.

  | Removed in 1.0                        | Replacement                              |
  | ------------------------------------- | ---------------------------------------- |
  | `/mentor/conversation`                | `/conversation`                          |
  | `/mentor/conversation/read`           | `/conversation/read`                     |
  | `/mentor/entries`                     | `/conversation/entries`                  |
  | `/mentor/entries/{entryId}`           | `/conversation/entries/{entryId}`        |
  | `/mentor/entries/{entryId}/thread`    | `/conversation/entries/{entryId}/thread` |
  | `/mentor/entries/{entryId}/vote`      | `/conversation/entries/{entryId}/vote`   |
  | `/mentor/turns`                       | `/conversation/turns`                    |
  | `/mentor/turns/{turnId}/status`       | `/conversation/turns/{turnId}/status`    |
  | `/mentor/events` (server-sent events) | `/conversation/events`                   |

  The 0.95 web page uses `/w/{workspaceSlug}/conversation`. The redirect from the old web page `/w/{workspaceSlug}/mentor` stays because messages that were sent already use it. The 1.0 HTTP API does not redirect the removed endpoints.

  Slack message metadata and button action identifiers `heph_entry`, `heph_notice` and `heph_feedback` keep their names. Existing messages depend on them.

  ### Enum values removed in 1.0

  | Current type / field                                                                                                                                                      | Removed value        | Replacement                |
  | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------- | -------------------------- |
  | `MentorTurn.waitingFor` → `ConversationTurn.waitingFor`                                                                                                                   | `FREE_HEPH`          | `CAPACITY`                 |
  | `MentorEntry.kind` → `ConversationEntry.kind`                                                                                                                             | `HEPH`               | `ANSWER`                   |
  | `ReviewFeedback.location`, `ReviewFeedbackDetail.location` (`FeedbackLocation`)                                                                                           | `HEPH`               | `APP`                      |
  | `AgentBinding.purpose`, `AvailableLlmModel.purposes[]`, `LlmConnection.purposes[]`, `WorkspaceLlmConnection.purposes[]`, `LlmUsageByPractice.purposes[]` (`AgentPurpose`) | `MENTOR`             | `CONVERSATION`             |
  | `UsageSourceType`, including `LlmUsageByJobType.jobType` string values and stored usage rows                                                                              | `MENTOR_TURN`        | `CONVERSATION_TURN`        |
  | `Delivered.bodyRole`, `Queued.bodyRole` (`PrivateFeedbackHistory.BodyRole`)                                                                                               | `MENTOR_NOTES`       | `CONVERSATION_NOTES`       |
  | `ResultDecision.decision` (`ConversationDecision`)                                                                                                                        | `MENTOR_UNAVAILABLE` | `CONVERSATION_UNAVAILABLE` |

  `CAPACITY` means every conversation slot of the deployment is taken.
  The field name stays `waitingFor`. This value changes only in 1.0.

  ### Data exports in 1.0

  In personal-data exports, `notification_subscription.kind` changes from `MENTOR_DIGEST` to `WEEKLY_DIGEST` in 1.0.
  Unsubscribe links stay unchanged because they use persisted UUIDs.

  ### DTO fields removed in 1.0

  | Current field                              | Replacement                                      |
  | ------------------------------------------ | ------------------------------------------------ |
  | `FeedbackCopy.mentorEntryId`               | `FeedbackCopy.conversationEntryId`               |
  | `WeeklyDigestFeedback.mentorEntryId`       | `WeeklyDigestFeedback.conversationEntryId`       |
  | `WeeklyDigestFeedback.mentorParentEntryId` | `WeeklyDigestFeedback.conversationParentEntryId` |
  | `WorkspaceAiOption.mentorReady`            | `WorkspaceAiOption.conversationReady`            |
  | `WorkspaceOnboarding.mentorRefusal`        | `WorkspaceOnboarding.conversationRefusal`        |

  ### Schema names removed in 1.0

  | Removed schema            | Replacement                     |
  | ------------------------- | ------------------------------- |
  | `MentorConversation`      | `Conversation`                  |
  | `MentorEntry`             | `ConversationEntry`             |
  | `MentorEntryPage`         | `ConversationEntryPage`         |
  | `MentorLink`              | `ConversationLink`              |
  | `MentorRead`              | `ConversationRead`              |
  | `MentorReadRequest`       | `ConversationReadRequest`       |
  | `MentorSubmission`        | `ConversationSubmission`        |
  | `MentorThread`            | `ConversationThread`            |
  | `MentorThreadSummary`     | `ConversationThreadSummary`     |
  | `MentorTurn`              | `ConversationTurn`              |
  | `MentorTurnPartial`       | `ConversationTurnPartial`       |
  | `MentorTurnRequest`       | `ConversationTurnRequest`       |
  | `MentorTurnStatusRequest` | `ConversationTurnStatusRequest` |
  | `MentorVoteRequest`       | `ConversationVoteRequest`       |

  The API tag `Mentor` becomes `Conversation`. Each operationId that contains `Mentor` uses `Conversation`, with duplicate words removed: `getMentorConversation` becomes `getConversation`, and `markMentorConversationRead` becomes `markConversationRead`.

  The problem-type identifiers `/problems/mentor-refused` and `/problems/mentor-rejected` become `/problems/conversation-refused` and `/problems/conversation-rejected`.

  ### Operation IDs removed in 1.0

  | Removed operation ID         | Replacement                    |
  | ---------------------------- | ------------------------------ |
  | `getMentorConversation`      | `getConversation`              |
  | `markMentorConversationRead` | `markConversationRead`         |
  | `listMentorEntries`          | `listConversationEntries`      |
  | `deleteMentorEntry`          | `deleteConversationEntry`      |
  | `getMentorThread`            | `getConversationThread`        |
  | `clearMentorVote`            | `clearConversationVote`        |
  | `setMentorVote`              | `setConversationVote`          |
  | `submitMentorTurn`           | `submitConversationTurn`       |
  | `updateMentorTurnStatus`     | `updateConversationTurnStatus` |

- On the Practice reviews overview, the card titles Reviews, Results, Feedback and "Delivered and withheld" now open their tab with the same period.
- Your Practice profile explains how to read it: what a practice is, what each standing and trend means, and when a feedback card appears and resolves. It is open on your first visit, and **How to read this page** closes it or brings it back.
- You can now run practice reviews and conversations on a model endpoint inside your own network, for example vLLM or Ollama on your own GPUs. List the endpoint's host names, IP addresses or CIDR ranges in the new optional `HEPHAESTUS_LLM_EGRESS_PRIVATE_HOSTS` on the server and the worker.

  To permit plain `http://` for those hosts only, set `HEPHAESTUS_LLM_EGRESS_PRIVATE_HOSTS_ALLOW_HTTP=true`. On Kubernetes, set `config.llmPrivateHosts` and `config.llmPrivateHostsAllowHttp`, and open the network path with `networkPolicy.modelEndpoints`.

  Without these settings, nothing changes: a provider must still be a public HTTPS host. Only private addresses can be allowed. Loopback and link-local addresses stay blocked, and so do the cloud metadata and credential ranges of Alibaba Cloud (100.100.100.200), AWS (fd00:ec2::/32), Google Cloud (fd20:ce::/48), Akamai (fd00:a9fe::/32), Scaleway (fd00:42::/32) and Oracle Cloud (fd00:c1::/32). A range wider than /16 for IPv4 or /48 for IPv6, such as 10.0.0.0/8, or one that covers the server's own address stops startup. List the network your model server is in.

- The waiting, running and on hold figures of the review queue now open exactly the reviews they count, filtered by queue state.
- A pull-based host that follows a commit channel can now apply it with the Helm chart. Set `HEPHAESTUS_STACKS=chart` and put your chart values in `/etc/hephaestus/chart.yaml`. Each promotion still verifies the signed channel and its commit lock first, and then runs one `helm upgrade --install` with the images that the lock names. When the migration or a Pod fails, Helm rolls the workloads back; it does not roll back the database. An upgrade that a reboot or a timeout cut off is rolled back on the next tick before it runs again. The chart stack refuses a release channel, because it cannot verify the release's signed chart package yet. The optional settings `HEPHAESTUS_CHART_RELEASE`, `HEPHAESTUS_CHART_NAMESPACE`, `HEPHAESTUS_CHART_PROFILE` and `HEPHAESTUS_HELM` name the release, its namespace, the chart profiles in the order they apply (for example `"small small-16gib"`) and the Helm binary. The reconcile unit no longer requires Docker, so a host without it can run the reconciler.
- **Operators:** `conversation` is now a reserved workspace slug. If a workspace uses this slug, rename it in workspace settings before you upgrade. The database migration stops if it finds this slug.
- Delayed pull-request, merge-request and submitted-review reviews use the work saved when their event was recorded. Later edits cannot replace those words, state or people. Reviews without that original record are withheld.

  **Operators:** Deploy matching runtime versions through the coordinated upgrade procedure. Earlier events have no saved original. Read the migration guide before upgrading or restoring an earlier release.

- The admin lists of reviews, results and problems can now be read oldest first, as the feedback list already could.
- Practice reviews start with practices that have no current observation, then the ones reviewed least recently. Practices with the same captured sources wait briefly for the first model response so providers can reuse prompt context. Admins can see how much of each review's input came from cache, with the total input count in its technical details. Missing cache reports and very small percentages have distinct labels.
- Docker review sandboxes now use the limits that `SANDBOX_MEMORY_BYTES`, `SANDBOX_CPUS` and `SANDBOX_PIDS_LIMIT` set. Before, every review got 4 GiB of memory, 2 CPUs and 512 processes, whatever these settings said. The new defaults are 3 GiB, 1 CPU and 256 processes. The memory limit covers the sandbox's temporary file systems plus room for its processes, measured on one review on release 0.82.0. The CPU limit is a share of CPU time, not a reserved core. Each concurrent review now needs 1 GiB less memory headroom on the host. The number of reviews that run at once does not change. The Compose file now also passes `SANDBOX_PIDS_LIMIT` to the worker.

  **Operators:** with the Docker sandbox runtime, if you set `SANDBOX_MEMORY_BYTES` below 2,751,463,424 bytes (about 2.6 GiB), raise it before you upgrade. The worker now refuses to start with less.

  On Kubernetes, remove `SANDBOX_MEMORY_BYTES` and use the chart's [sandbox sizes](https://docs.hephaestus.build/admin/sandboxes#sandbox-sizes).

- The admin review list can now show only the reviews that wait, are on hold for budget or run, as the queue counts them.
- The review sandbox no longer carries the feedback composer. A sandbox only measures and admits results. The worker composes all feedback after the sandbox ends. The internal API routes `POST /internal/llm/prepare-feedback` and `POST /internal/llm/public-feedback-history`, which only the review sandbox called, are removed. Run a server and review sandbox image of the same release. No configuration changes.
- The worker now watches the Pods, Jobs and ResourceQuotas of the sandbox namespace and answers its review claims and readiness checks from that view. It no longer sends the Kubernetes API a request on each claim poll or readiness probe, so a slow API server no longer slows the claim loop. The worker reports not ready while it cannot watch the namespace, and becomes ready by itself once it can.

  **Operators:** the chart's Role adds `watch` on `resourcequotas` in the sandbox namespace. If you replaced the chart's Role with your own, add that verb before you upgrade.

- The chart now writes one sandbox quota for reviews and one for Hephaestus conversations, and derives both from your workers' replicas, reviews and conversation turns. Hephaestus's sandboxes can no longer take the room of a review, and reviews can no longer take Hephaestus's. The quotas count what sandboxes request, so a node holds as many reviews as their measured use allows. The single-node profiles now run up to 8 conversation turns at once, so several people can talk to Hephaestus at the same time. The [profiles guide](https://docs.hephaestus.build/admin/helm-chart#profiles) gives the worker rollout and drain budgets for later schema-compatible upgrades. The upgrade to 0.95.0 stops every runtime role before migration. The Hephaestus host requests 50m of CPU with a limit of one CPU.

  **Operators:** remove `worker.sandbox.quota.pods`, `worker.sandbox.quota.cpu` and `worker.sandbox.quota.memory` from your values before you upgrade. The chart refuses them now. `worker.sandbox.quota.enabled` stays. If your sandbox RuntimeClass adds a Pod overhead, such as gVisor or Kata on some clusters, set `worker.runtime.podOverhead` to it, so that the quotas count it. `priorityClasses.reviews` and `priorityClasses.conversations` must now name different classes; the chart refuses to render otherwise. On the single-node profiles, Hephaestus can wait up to a minute after an upgrade, until the new worker removes the old worker's Hephaestus sandboxes.

- On Kubernetes, sandboxes request the memory they use instead of the memory of files they rarely write, so one node holds many more of them. A review sandbox requests 640 MiB instead of 3 GiB, the Hephaestus host 256 MiB instead of 2 GiB, and a turn sandbox 160 MiB instead of 1.6 GiB. On the 16 GiB profile, the sandbox quota now holds three reviews beside the Hephaestus host and its idle turn sandboxes, and two while a turn runs, where it held one and none; its CPU limit of 8 sets this, so another quota holds another number. Temporary files now sit on the node's disk, and only `/run` stays in memory. Every sandbox volume on the node's disk has a size limit and every sandbox container a disk limit, so no sandbox can fill a node's disk; a review whose sandbox passes them is evicted and spends a retry. `SANDBOX_MEMORY_BYTES` now applies to Docker only.

  **Operators:** sandbox nodes must use encrypted storage, because a review's repository and temporary files are now on their disk. If you set `SANDBOX_MEMORY_BYTES` on Kubernetes, remove it.

- Set the new optional `SECURITY_CONTACT` (chart value `webapp.securityContact`) to publish `/.well-known/security.txt` with your own security contact. When `APPLICATION_CLIENT_URL` is a single `https://` origin and workspace addresses are off, the file also names that address as its canonical location. Without `SECURITY_CONTACT`, the webapp serves no `security.txt`; it no longer ships one that names the project's former host and a personal address. The file renews its expiry date at each start.
- Practice reviews keep one time order, newest or oldest first, above the tabs for every list. Results still offer "Most actionable first".
- The sidebar separates your pages under **You**, shared pages under **Workspace**, and workspace setup under **Administration**. Practice profile and Practices across the workspace each have a direct link. The admin Teams page is now **Team setup** so it is distinct from the workspace Teams page.
- The bundled PostgreSQL now sizes its memory settings and its connection limit from its container's memory limit, 4 GiB by default (`POSTGRES_MEM_LIMIT`), and records statement statistics with `pg_stat_statements`. At the default it allows 256 connections instead of 100, enough for the old and the new roles of a rolling update. **Operators:** the PostgreSQL limit is new; if the host has less free memory, lower `POSTGRES_MEM_LIMIT` before you upgrade.
- The `small` chart profile bounds GitHub deliveries to 4 GiB and each GitLab, Slack and Outline stream to 512 MiB.
  All four streams keep deliveries for at most seven days. Byte limits can remove them sooner.
  The broker file budget is 8 GiB, with a 10 GiB claim for fresh storage and 30-day durable expiry.

  **Operators:** before you upgrade an existing installation, keep its current `nats.jetstream.maxFileBytes` in your site values.
  This preserves the existing broker budget and immutable claim template. Do not shrink its PVC.
  Verify an off-host backup and test its restore before you shorten stream limits.
  Apply smaller stream bounds through the guarded limit-update procedure, then return the destructive-update flag to false.
  A higher limit cannot recover deleted messages.

- Every runtime role now writes its logs as Elastic Common Schema JSON, with the running version, the deployment environment and the runtime role on each line. Log lines name exceptions by class and frames without their messages, never contain a sandbox transcript, and no longer repeat the database's message for a failed statement. Hephaestus no longer sends errors to Sentry. An optional example ships the service logs to a Loki that you run. **Operators:** remove `SENTRY_DSN`, and update log queries and dashboards for the new field names.
- Operators can disable additional authentication confirmation on isolated test instances with `HEPHAESTUS_AUTH_ASSURANCE_ENFORCED=false`. Settings show the effective policy. Production protection stays enabled by default; saved passkeys and policies remain intact.
- The release now includes Prometheus alert rules that you load as they are, in `deploy/observability/hephaestus-alerts.yml`, each with unit tests. Besides the earlier example alerts, they warn when PostgreSQL cannot archive its WAL, when no PostgreSQL backup completed in 30 hours, when the PostgreSQL or NATS JetStream volume or a node disk fills, when provider events stay undelivered on the broker, when an agent job waits more than an hour for a worker, when a worker's sandbox isolation probe fails, and when a certificate that cert-manager manages expires within a week. The server now reports a failing WAL archive in `database_wal_archive_failing`. Alerts that put data at risk have `severity: critical`, the others `warning`. The cluster alerts need kube-state-metrics, the kubelet metrics, node-exporter and cert-manager metrics, as the observability guide lists. If you copied the example rules from the guide, replace them with this file: the agent-job failure rule there read a metric name that does not exist, so it never fired.
- Your light, dark or system theme now stays the same when you switch between workspace addresses. New visitors start with the system theme instead of dark.
- Hephaestus no longer keeps five unused stores: the Outline event log, earlier consent notices, earlier survey submissions, review-job idempotency keys and model reasoning flags.
  Before it removes earlier survey submissions, the 0.95.0 upgrade copies each submission that has no current participation record.
  Existing participation records keep their current answers.

  **Operators:** stop every runtime role before the 0.95.0 upgrade.
  Back up the database and verify that it restores first.
  The upgrade deletes the rows in these unused stores.
  An image rollback cannot restore those rows. Recovery needs the verified backup.

- The webapp container and the maintenance page now run as an unprivileged user on port 8080, need no added capabilities and work with a read-only root file system. They write only to `/tmp/hephaestus-webapp`. The bundled Compose stacks already use these settings. **Operators:** if your own proxy, health check or `docker run -p` mapping sends traffic to the webapp container's port 80, change it to port 8080, and mount a directory that UID 101 can write at `/tmp/hephaestus-webapp`.
- The webhook receiver now names why it could not store a delivery. Each `503` it answers has a log record with `event.name=webhook.publish.failed` and a reason: a timeout, no responders, a dropped or closed connection, a full stream, or a rejected message. Within 8 seconds it also retries failures that the event broker answers at once, instead of retrying once. A delivery that GitHub sends again within 3 hours is stored once, which covers the receiver's own redelivery requests; existing streams take the longer window at the next start. A storage stall longer than 8 seconds still ends in `503`.

  **Operators:** if you set `HEPHAESTUS_WEBHOOK_PUBLISH_TIMEOUT` or `HEPHAESTUS_WEBHOOK_PUBLISH_MAX_RETRIES`, delete them; the receiver ignores them now. Set `HEPHAESTUS_WEBHOOK_PUBLISH_DEADLINE` (default `8s`, below `10s`) if you need another limit.

- The webhook receiver no longer needs the database. It starts and keeps accepting GitHub, GitLab, Slack and Outline deliveries while PostgreSQL is down, for example during a restore or a database upgrade, and the server processes them when it is back. The receiver needs no database settings and no encryption keys; you can remove them from the webhook container. Each Outline subscription now posts to its own address, and its signing secret comes from the webhook routing secret; Hephaestus moves existing subscriptions to their new address by itself shortly after the upgrade. Slack channel consent reaches the receiver through NATS.
- Webhook streams now keep deliveries for 7 days instead of 180 (`HEPHAESTUS_WEBHOOK_STREAM_MAX_AGE`, and `webhook.stream.maxAge` in the Helm chart). A busy stream now stays far below its size limit, so the broker's disk use stays bounded, and the new alert `HephaestusWebhookStreamNearByteBound` warns you when a stream stays above half of that limit for an hour, before it would delete deliveries that were not read yet. This does not make a slow broker faster: that depends on the disk under it.

  **Operators:** an existing stream keeps its 180 days until you apply the new limit once. The webhook receiver logs `limit change withheld` at each start until then. The migration guide gives the steps for Docker Compose and for the Helm chart, which now has `webhook.stream.allowDestructiveLimitUpdates` and `webhook.stream.limitUpdateTimeout`.

- Workers and the server now coordinate only through the database. The WebSocket channel between them is gone, so a worker no longer opens a connection to the server, and a server restart no longer disconnects the workers. A cancelled review stops its model calls at once; its worker stops the sandbox within one heartbeat. Each worker signs its sandboxes' credentials with a key that it keeps in memory.

  **Operators:** delete `HEPHAESTUS_WORKER_REGISTRATION_TOKEN`, `HEPHAESTUS_HUB_URL` and any `hephaestus.worker.hub.token.*`, `hephaestus.worker.control.*` or `hephaestus.worker.heartbeat.*` settings, which Hephaestus no longer reads. Move alerts and dashboards off the removed metrics `worker.control.*`, `worker.heartbeats.*`, `worker.hub.*`, `worker.token.exchange` and `worker.jwt.verify`; `attempt.token.verify` replaces the last one. A practice review that still runs when you upgrade is requeued by the server and spends no retry.

  If the server cannot resume an in-flight review, it ends the claim and closes the review after a fresh timeout, with a recorded upgrade failure. Admitted results stay available. This maintenance also runs when review execution is disabled.

- Workspace hosts work when the base domain contains two consecutive hyphens.
  **Operators:** On a repeat one-host installation, select standard apex certificates, repeat the workspace-subdomain issuer options, or pass the intended custom certificate manifest.
  The installer stops before changing the host if this choice is missing, so it cannot replace wildcard TLS with an implicit apex-only certificate.

### Patch Changes

- Practices across the workspace loads with its placeholders alone, as the Practice profile does: no "Counting where everyone stands…" line and no note when the counting takes long.
- On Practices across the workspace, a group's bar now stands in a bordered box, as the Practice profile's summary does, with a separator below.
- On Practices across the workspace, the You bracket spans your whole part of the bar. Screen readers hear which part you are in.
- The Activity page now uses the same width as Workspace activity in every state. Its width stays the same while it loads or when your account is unavailable.
- You can request a practice review again from your own open work on the Activity page: your own pull requests and the issues assigned to you. Once the review is requested, a link takes you to it on your practice profile.
- The **Upgrade guide** link on the instance **Release** card now opens the new Upgrade page of the admin guide. That page collects the upgrade procedure, failed-migration recovery, rollback and update checks in one place. The admin guide is now grouped into Deploy, Configure, Operate, Security and Policies.
- While the next page of an admin review list loads, placeholder rows now continue its table under its columns.
- An administrator who has not verified a passkey now stays on the workspace page they open, such as Hephaestus or Teams, instead of landing in Settings. Protected administration still requires passkey verification.
- The wrapper process of each practice review sandbox uses about 20 MiB less memory, because it runs as compiled JavaScript.
- The AI choice now says which models each answer permits and where requests may go. It no longer promises that one answer gets faster or stronger models, because both answers that allow AI can use the same model. **No AI** now says it stops new AI requests, since earlier feedback stays readable.
- The proxy now limits the model calls that one practice review or one Hephaestus conversation has in flight at once, to the most that its own runner opens: 2 for a conversation turn, and 12 for a review at the default practice concurrency of 3. A call past the limit is refused before it reaches your provider, so no single review takes more than its share of your provider's capacity. A refused call asks again and keeps its result: practice scripts now wait out such a refusal instead of leaving a call unrated. `sandbox.gateway.calls_in_flight.refused` counts the refusals. No action is needed.
- Cmd or Ctrl with a number switches browser tabs again, instead of switching workspace. Switch workspaces from the workspace menu in the sidebar.
- Update the bundled proxy to Traefik 3.7.16 with the Go certificate-verification fix. Image checks now distinguish the supplied NATS broker configuration from custom certificate-verifying deployments.
- A host that follows a commit with the Helm chart reports the commit as its version, as a Compose host does. Before, it reported `0.0.0-<commit>`, and the promotion's check of the public version failed although the host ran the right commit.
- On the Helm chart, a practice review that is retried after an upgrade or a lost worker prepares its repository again instead of failing. The server and the worker now keep Git's configuration on a writable volume, because their root filesystem is read-only.
- An upgrade of the Helm chart no longer restarts the bundled PostgreSQL and NATS when their images did not change. Before, every new release restarted both, so the database and the broker were briefly unavailable on each upgrade.
- A practice review no longer records a result that says something is missing from the repository, such as an error handler, unless the review searched the whole repository. Before, such a claim could reach feedback when the review had read only the changed file. The check reads every text of the result for a short list of usual wordings, so a claim in other words can still pass. When a repository was captured only in part, no search counts, and such a result is withheld.
- On Kubernetes, a worker that has just started no longer takes practice reviews or conversation turns before its sandbox isolation probe passed. Until then, the work stays queued, so reviews no longer fail and conversations no longer show "Hephaestus could not start" after a deploy.
- A review job whose frozen practice assignment is no longer available now fails once with its reason recorded. Before, the worker claimed it again every second and never ended it.
- Code blocks offer Copy and no longer offer Download. This applies everywhere a code block shows: in Hephaestus's answers, feedback, practice guides, practice reviews and the legal pages.
- The Read more guide on intent-revealing comments links its code-comment study through the paper's DOI, so the source link keeps working.
- On your Practice profile, an observation now opens with its available explanation, problems and next steps, evidence, and recorded feedback links. A review links to that exact observation in its practice, including when it is older than the loaded history.

  Recorded activity now shows readable event names.

- When writing a review's feedback runs out of time, Hephaestus now tries again for the feedback still open. Before, it withheld that feedback at once, so a review could post on the pull request while the same review's practice page and conversation feedback were missing.
- The admin guide has a configuration reference that lists every variable you can set, with the setting it controls, its default, whether it is required, and what it does. Three Compose settings were ignored and now take effect: `ITEM_EVENT_LEDGER_PENDING_RETRY_AFTER`, `ITEM_EVENT_LEDGER_PENDING_LAPSE_AFTER` and `ITEM_EVENT_LEDGER_SWEEP_BATCH_SIZE` replace the `SIGNAL_LEDGER_*` names, and `PRACTICE_REVIEW_BACKFILL_MAX_ITEMS` replaces `PRACTICE_REVIEW_BACKFILL_MAX_ARTIFACTS`. To apply a value that you set under an old name, rename it in `.env`. `PRACTICE_REVIEW_PROGRESS_FOOTER` and `HEPHAESTUS_RELEASE_PIN_SKIP` are gone from the templates because nothing reads them.
- Slack describes Hephaestus by what it does, and the channel notice says that channel messages give each person private feedback and help Hephaestus answer them.
- Pull and merge request reviews now date the title and description they read to the moment they read them. Reviews no longer say these words were kept from an earlier point. If the work changes before the review reads it, that review still stops instead of reviewing the new words.
- An open observation on your Practice profile now shows each problem's severity after its number: Critical, Major, Minor or Trivial.
  The badge is the one workspace admins see, so a problem that blocks the work and a small gap no longer look alike.
- The web app now uses DOMPurify 3.4.17, which fixes security advisories in the HTML and SVG sanitizer of 3.4.16.
- Separator dots between short facts now sit on the middle line of the text. This covers review results, review cards, sign-in links and integration resources.
- Separator dots in scans, sync details, review details and list rows now use the same centered style.
- A standing based only on earlier reviews now reads "Based on earlier reviews, the criteria might have changed" on the Practice profile and on Practices across the workspace, as plain words with no tooltip. The same words show when the original criterion version is unavailable.
- While the next page of a paged list loads, placeholders in the shape of its rows now continue the list. This covers the activity log, review timelines, audit, user and scan tables, and repositories in the generated-paths settings.
- Evidence-copy receipts no longer keep the identities of the people a review copied after the review job is deleted. When the job retention removes a review job, 90 days after it ends by default, the worker that held the copy confirms that it is gone, its receipt's identities are cleared, and the receipt is deleted. The data retention page and the record of processing state this period.
- The next step on open feedback now reads as its call to action.
  Its band has a light blue wash, a narrow blue line on its left edge and the footprints icon in blue.
  Feedback you marked, or that closed, keeps the next step on the plain gray ground.
- A feedback card now says its clean run in one muted line above the bar: "2 clean in a row · 1 more resolves it".
  The practice's label in its group's table uses the same words.
  The rule on how the feedback resolves moves into an (i) beside "Work reviewed for this practice".
  Older work on the timeline is one short line with "…" before the first piece shown, without a count.
- Feedback cards now name the kind and number of work the pattern recurs in beside their state, such as "Recurring in three pull requests"; hovering, focusing or tapping it lists each piece of work, linked.
- Feedback cards now stand clearly apart.
  There is more room between them, each card has a stronger edge and a faint shadow, and the rules inside a card are lighter.
- Feedback comments on GitHub and GitLab are posted as plain text: formatting, links, images, HTML and comments in the feedback text appear exactly as written. A name that starts with @ and a reference such as `#12` or `!3` appear as code, so they notify no one and add no link to another issue or merge request, also when Hephaestus edits an earlier comment. A line that starts with a slash no longer runs a GitLab quick action.
- On your Practice profile, each piece of work behind a feedback card now shows its own number, such as #21 or !24, instead of "pull request" for every one.
- In your Practice profile, an empty Resolved and closed tab now uses the tab's own words.
- Practice feedback no longer goes out with a link that the review evidence did not supply, an @-mention or Slack mention, raw HTML, an image, or hidden or direction-changing characters. The review on the work is composed again without them in the same review. A practice-page card or conversation note that contains one is not sent.
- On a feedback card, the dashed line to the work still missing now keeps one even dash pattern across each gap, instead of a longer dash where two dashes met.
- On a feedback card, the pieces of work that needed attention now show the Not met wrench in its tone under "Work reviewed for this practice", instead of a neutral dot.
- Pull-based deployment: promoting staging with **freeze** now moves it to the release or commit you name and keeps it there, so one promotion replaces "promote, then freeze". Freezing what a host already runs restarts nothing. Production follows only manual promotions, so it can no longer be frozen; to stop a host from applying anything, disable its reconcile timer. A host on older tooling needs one promotion without **freeze**, to a release that includes this change, before a frozen promotion to a new target applies.
- A GitHub webhook delivery that the receiver answered with a redirect now counts as failed and is redelivered, as GitHub counts it. The example alert rules now also warn when GitHub refuses redeliveries or when the server cannot read the GitHub App's deliveries.
- Issues and pull requests of a GitHub repository that took the name of a renamed repository no longer stop its sync. Before, events for the new repository could be stored under the renamed one, and the sync of the new repository then stopped at every start. The next sync moves such work to the right repository. Work that a workspace already tracks, or whose number the right repository already uses, stays where it is, is counted in the new `github.misfiled.work` metric, and the rest of the sync continues. New reviews and comments on such work are not stored until a maintainer moves it.
- A GitLab workspace that follows selected projects no longer adds people only because they belong to the group. People become members with Reporter access or higher to a chosen project, or through membership of a subgroup that contains it. Workspace owners always stay, and group admins with such access stay admins. Changes apply at the next successful sync or **Sync now**. If GitLab does not list a chosen project or subgroup completely, the current members stay. Workspaces that follow all projects are unchanged.
- On the last step of creating a GitLab workspace, Enter in the display name or URL slug field now creates the workspace. If a field has a problem, the focus goes to that field. Enter in the project search still only searches.
- When you create a GitLab workspace with a short name or a name with no letters from a to z, **Create workspace** no longer turns off with no reason. When you press it, the form says how to fix the URL slug and takes you to the field.
- Opening user settings or instance administration keeps the selected workspace in the navigation.
- GitLab syncs now respect it when GitLab says something is not there. A sub-issue moved out from under its parent no longer keeps the old parent. A project with a pending e-mail invitation still syncs its members. A merge request whose head has no pipeline no longer shows the pipeline of an earlier read.
- Under the practice groups, Practices across the workspace and the Practice profile now say that group colors are not a rating.
  The colors only tell the groups apart.
- In All practice groups, a practice named in a group's summary now shows the same gray pill with the group's icon as in the tables. Prose and the weekly digest keep the plain pill.
- The server now uses Guava 33.7.2, which fixes the security advisory CVE-2026-102554. graphql-java still bundles its own copy of Guava 32.1.2. The release's vulnerability policy records that copy as not affected: the flaw is reachable only through Java deserialization, and a build check prevents any Java deserialization in the server. No action is needed.
- Links to other sites in practice guides, feedback and Hephaestus's replies now show the outbound icon and keep the text colour until you hover them. A screen reader announces that they open in a new tab.
- The bullets of a practice guide's lists now have the same gray as the bullets under a practice in the Practice profile's tables, so a line is easier to find.
- When the cluster is slow to answer, Hephaestus keeps working on your question. Before, Hephaestus could lose its place and start your answer again, which made you wait twice as long.
- On a phone, the Ask Hephaestus panel's message field keeps the page's remove button, Stop and Send apart while Hephaestus answers. Empty message fields leave more room for reading and still grow as you type. A thread closes before you return to the conversation, including when its reply field had focus. Retry shows when older messages are loading. Hephaestus waits until the conversation is loaded before accepting a question, and preserves your draft if a later load fails. Screen readers hear when the thread is loading.
- Hephaestus's context folder separates file staging from the commands run for a turn. Those commands cannot request the rights used to add files.
- Deleting a message in Hephaestus now says that you cannot undo it. When you view another member's empty Hephaestus conversation, it says whose conversation it is and what appears there.
- Hephaestus now sees when a past practice review result was ended and the reason Hephaestus recorded for ending it. The result keeps the outcome it recorded.
- Hephaestus marks an answer that failed and a message that was not sent, so the line that needs you stands out. Try again, Retry and the other recovery buttons in the conversation are easier to tap.
- Hephaestus no longer fails a question with "Hephaestus could not start" when its host starts quickly: the worker now accepts the host's connection as soon as it launches the host. A question whose host still does not start tries one fresh host before it fails. When a sandbox ends abnormally, the worker logs why, for example out of memory, an image that does not pull, or an exit code, and the new `sandbox_exits_total` metric counts each end by sandbox kind and reason.
- A Hephaestus conversation or thread that loads quickly no longer flashes a loading placeholder, and the placeholder fits a narrow phone screen.
- Hephaestus keeps answering in a long conversation. When the conversation grows past what the AI model can read, Hephaestus summarizes the earlier part, also with a reasoning model. When the AI model stops in the middle of an answer, Hephaestus says that the model stopped responding.
- While Hephaestus answers, one Stop button sits beside Send. It names itself when you point at it.
- In the Ask Hephaestus panel, Escape in a thread goes back to the conversation. Press Escape again to close the panel.
- Hephaestus reads a shorter record of your recent feedback. When it needs more of a long delivered piece, it reads that piece on its own.
- Hephaestus answers questions about your review runs faster in workspaces with many reviews.
- Hephaestus now sees when Hephaestus captured the work a past practice review read, when that time is known. Hephaestus also sees whether that pull request or issue as Hephaestus stores it now still matches the reviewed version, including after an edit of only its title or description. Reading this history ends no result and changes no recorded outcome.

  Marking feedback Addressed records your response. Only a later practice review can record a new result.

- Earlier practice review history that is kept in a workspace no longer stops Hephaestus from answering. When Hephaestus cannot tell whose work a kept review run was about, it leaves that run out and treats its list of review runs as incomplete.
- Hephaestus now has the completion state of a practice review alongside the status of its run. Its review history also supplies counts of practices judged, reused, withheld or pending for you on the reviewed work. Unavailable counts remain unknown.
- When Hephaestus cannot be shown, a message says so instead of Hephaestus disappearing. It offers Retry, and Reload page when Retry did not help or Hephaestus did not load. The message goes when Hephaestus is back.
- Hephaestus's record of your feedback no longer holds feedback that waits for a reviewer's approval, that a reviewer rejected, that was withheld or replaced, or that an admin withdrew. It holds only feedback that is ready for you, delivered, failed to deliver, or whose delivery is not confirmed yet.
- Hephaestus answers in a few plain sentences and offers to go deeper, instead of explaining how feedback is prepared or delivered. When it cannot see something, it says so in one sentence.
- Opening the Ask Hephaestus panel again on a thread you replied in no longer brings up the keyboard on a phone. A thread now says when live updates are paused, as the conversation does.
- On a touch screen, including a tablet with a keyboard, Enter in the Hephaestus message field starts a new line. Select Send message, or press Cmd+Enter or Ctrl+Enter, to send.
- A failed Hephaestus reply now records why it failed, in the `failure_cause`, `failed_call` and `failed_call_status` columns of its `mentor_turn` row: the Hephaestus host's reason, or the kind and status of its last failed model call. The cause stays after the worker restarts. Each failed model call of a conversation turn is logged as one warning with its turn. [Observability](https://docs.hephaestus.build/admin/observability) describes the columns and the log lines.
- A Hephaestus reply no longer fails when the usage of one of its model calls cannot be recorded. The call is counted as unbilled in the worker's metrics instead.
- The dots in a record's "State and history" now sit exactly on the line. Each dot is centered on its first text line, also next to an icon.
- Requests to GitHub, GitLab, Outline, Slack sign-in, the release check and the ECB rate feed now appear in the server's HTTP client metrics, and in its traces when tracing is on, like its other outbound requests.
- The server's check for finished reviews to process, a developer's newest result and the reviews of an item now use indexes, so they stay fast as review history grows. The upgrade builds the new indexes without blocking writes; on a large database, the first start after the upgrade takes longer while it builds them. It also removes two `activity_event` indexes that duplicated others.
- On the instance **AI models** page, the models table and the settings card keep their shape while they load, so the page no longer jumps when they arrive.
- In instance administration, you can close the role change dialog while the change saves. If the change then fails, a message tells you.
- On Kubernetes, the sandbox isolation probe no longer leaves Pods behind when a worker stops during a probe, and a probe Pod that never gets a node no longer holds sandbox quota. Each run now takes 768 MiB of the sandbox quota instead of 1.5 GiB. Probe Pods that an earlier version left behind stay until you delete them once: `kubectl -n <sandbox namespace> delete pod -l hephaestus.build/isolation-probe=true --field-selector=status.phase!=Running`.
- The one-host k3s install now keeps memory and CPU for k3s and the host, and evicts Pods before the host runs out of memory. A host of 16 GiB gives Pods about 13.9 GiB. The next run of the installer applies this and restarts k3s.
- The Helm chart now runs practice reviews when the worker is enabled: before, the server submitted none and the workers claimed none. On Kubernetes, a review no longer fails at its start with "Workspace extraction failed: 2". A broker outage no longer takes every receiver and server out of service: readiness now reports only whether that Pod can serve, and the broker's state stays in `/actuator/health`, which alerts should read. `worker.conversationTurns` sets how many conversation turns one worker runs at once, and the single-node profile sets 8 so that its sandbox quota holds them. The chart also passes the settings that Compose installations could set and the chart could not: the research organization, public activity, the second currency for AI spend, the passkey requirements, the repository sync schedule, and implicit TLS or an unauthenticated relay for email. A new profile, `small-16gib.yaml`, applied after `small.yaml`, fits a single node of 16 GiB: the worker restarts in place for each upgrade (`worker.rolloutStrategy: Recreate`), so reviews and conversations pause for the drain, while the webhook keeps receiving. Git checkout is now on by default (`config.gitCheckoutEnabled`), because a worker cannot run a practice review without it.
- The installation guide link on the landing page opens the Helm chart guide, the install for new deployments.
- The landing and About pages list the six features of Hephaestus under the same names as the README and docs.
  The About page explains why Hephaestus exists and links the study behind that claim.
  Link previews show the label "Open-source practice feedback for software teams".
- A model call that returns after its review was cancelled or retried is now counted in the spending of the attempt that made it, at that attempt's price. It no longer drops, and it never changes the review's result or the attempt that runs now. This covers calls whose provider reported usage. It does not restore usage lost before this change. Before you upgrade, let old workers finish their running reviews with a graceful drain; queued reviews need not wait.
- Image checks now recognize that the reviewed launch binaries do not contain the certificate-verification code affected by CVE-2026-111943. The assessment is bound to the exact component hashes and advisory, and expires unless reassessed.
- When you share a link to Hephaestus or its documentation, the preview shows a shorter description. The preview image now names merge requests too.
- On the AI models pages, a provider, model or workspace-access change that finishes after you moved on no longer closes, locks or opens a sign-in prompt over the form you opened next, so your edits there stay. If a provider change needs a fresh sign-in, a notice says it was not saved. The save button shows "Saving…" while its own save runs.
- The worker log keeps each review's start, end and preparation failure. These records were dropped before. Each log record of every runtime role now names the release that the deployment runs, not `0.0.0-development`.
- Adding a repository by hand to a workspace connected with a GitLab or GitHub token now first asks GitLab or GitHub whether that workspace's own token can read it. Another workspace on the same server having synced the repository no longer lets it in. A repository the token cannot read is not added, and none of its work appears in the workspace.

  The token is only ever sent to the server its connection names. If the connection is reconnected, its token replaced or its server changed while the check runs, nothing is added. Try again. A GitHub token for a server other than github.com cannot add repositories by hand.

- On a workspace's **Members** page, searching, sorting, changing pages or rows per page no longer jumps to the top of the page. The members already listed stay on screen until the new list arrives. When you switch to another team or workspace, placeholders show until its members arrive, so you never see the wrong members.
- A first install no longer fails at random in its database migration. The server and worker roles waited for the migration by reading Liquibase's history in a way that created the change log table, so on an empty database a role could create it while the migration was creating it, and the migration failed. The roles now only read while they wait.
- A practice no longer fails when its review claims a search of the whole repository that it did not run. Hephaestus asks the review once to run the search or drop the claim. If the review does neither, the result is withheld with its reason, and the practice no longer ends as failed.
- Date and time fields now follow your light or dark theme, so their calendar icon stays visible in dark mode.
- A practice that a review never reached, because the review stopped first, now reads Withheld with the reason the review stopped instead of Done. Done again means that the practice recorded its observations.
- "Next step" on a feedback card and under a problem in an observation now carries a footprints icon, the steps to take next, instead of the card's state icon.
- Webapp images include nginx security fixes for request processing.
- Database migrations no longer fetch Liquibase's analytics settings from liquibase.com or send Liquibase usage analytics. Set `LIQUIBASE_ANALYTICS_ENABLED=true` to send them again.
- When you open an observation from a review, the practice panel now shows that observation directly below its tabs, also on a phone. The practice's introduction, picture and guide are now in the **Guide** tab, so your feedback and observations come first.
- Observation cards and the problem cards inside an open observation stand off the page with the stronger edge and faint shadow of a feedback card.
- "What was checked" in an open observation is now a two-column list: each term in its own column, its value aligned beside it, with a rule between pairs.
- An open observation now reads at a glance. Its section labels stand apart from the review's words, and the note on an unverified or historical observation is shown as a notice. Observation cards sit on the page like feedback cards.
- "Read it on this practice's Feedback tab" in an open observation now lands on that feedback card and marks it once with a short sheen; back on Observations, the observation is still found and open.
- An open observation shows the feedback it gave, if any, one box per piece that says where it went (on the work, on the practice page or in your conversation with Hephaestus), its delivery state, and, once it was delivered, a link to read it there. It no longer offers response controls; a response you already gave shows as one line.
- The dots of an observation's history now sit on the middle of the card's head, and the date beside each dot shares the dot's middle whether it has one line or two.
- An observation opened from a review now narrows the Observations tab to exactly that work, so "#15" no longer also shows "#150" or another repository's "#15".
- An observation opened from a review now shows while the rest of its practice's history still loads or could not load, and the tab no longer says "No observations match your filters" while that observation is still on its way.
- An observation on the developer pages shows only the feedback that was delivered to you. Feedback that is ready, withheld or failed to deliver no longer appears there.
- In an open observation, each problem now carries its number in a small circle before its title.
- On a practice's Observations tab every observation the search finds carries the blue bar, not only the one a review's link opened, and observations no longer repeat how their review started ("Requested").
- The Search field on a practice's Observations tab now clears with its own button in the foreground, instead of the browser's tinted one.
- A practice's Observations tab filters by outcome with the same chip as a review's practices, so you can keep more than one outcome. Its search field looks like the search in a filter's list.
- On a practice's Observations tab, the number beside the tab name now counts the observations shown, with the timeframe and the tab's filters applied, as the Feedback tab does. The separate "match your filters" line is gone. Reset appears only for the search or the outcome and clears only those, keeping the timeframe.
- A practice's level has the timeframe of Reviews of your work in its tab row, right of Guide: Last 7 days, Last 30 days, Last 90 days or All time, which stays the default. It narrows both the Feedback tab's cards and the Observations tab. Your open feedback card always shows, and a timeframe that hides every card says so and offers Show all time.
- Practice reviews and conversation turns now carry one kind of signed credential, an attempt token. A conversation turn's credential no longer names its conversation or account: the worker reads both from the turn itself. No action is needed.
- The app, the docs, and the Slack App Home now describe Hephaestus in the same words.
  Hephaestus reviews the pull requests, issues, and code reviews your team already writes against the engineering practices you choose.
  It gives each developer feedback that cites their work and names a next step.
- The About page, the landing page, link previews and the first-run introduction now describe Hephaestus in the same words as the README and the docs. The landing page names only practices that ship in the catalog.
- On the Practice reviews overview, "27 finished" and "2 running" are now one link each. Number and word are underlined together, as the other counts are.
- On the Practice reviews overview, the review time row now shows only "finished", which opens its reviews. Counts that no list can open are no longer shown.
- On the Practice reviews overview, "4 min oldest wait" now links to the review waiting longest. Number and words are underlined together, like "2 running" and "27 finished".
- The feedback listed under a review of your work now shows only feedback that reached you. Feedback that was withheld, still awaits approval, was rejected or failed no longer appears as if it were posted on the work.
- Back on a review in Reviews of your work, the row of the observation you opened last keeps the blue bar on its left edge.
- A review in Reviews of your work filters its practices by outcome, as the admin Observations tab does, instead of sorting them by severity from the Outcome heading.
- A review in Reviews of your work lists its practices under a gray heading per practice group, so a row names only its practice.
- Reviews of your work now show each review's status as a label, the same one workspace admins see in their list of reviews. Hover, focus or tap the label to read what the status means, for example that a partial review's results cover only the work it reached.
- In Reviews of your work, your latest review is framed in blue with "Latest review" in its corner instead of a "Latest" tag, its status stands over its time instead of in a column of its own, and What it saw puts the outcome counts on a line under the practice count.
- On Reviews of your work, the timeframe keeps its place top right when you track a work or filter the list. The tracked work joins the filters on the left.
- A page that cannot load now says why. A missing page, or one you cannot access, offers the way to the home page, and only a failed load offers Retry.
- A page shows its outline while it loads, and the page you return to after signing in says that it is signing you in.
- When an admin page needs a passkey, Hephaestus now opens a short confirmation page instead of your settings. It explains why, lets you add your first passkey without naming it, and takes you back to the exact page you were on once you confirm. If you close the browser prompt, you can try again from the same page, or leave with **Not now**.
- Browser tests now use a patched server that refuses private files such as environment files and the test runner’s access token. Deployed applications were not affected.
- Builds and contributor checks now use the patched Vite+ toolchain. Cached checks keep their existing input and environment controls.
- On a phone, the "Has open feedback" label in a group's table wraps its progress words onto a second line instead of cutting them off.
- A chart host whose upgrade was cut off now rolls back to the newest revision that Helm finished, not to a failed one. When Helm never finished a revision, as after a cut-off first install, the update fails and names the `helm uninstall` command that clears the release; the next update installs it again.
- Practice-script searches return matches correctly on macOS.
- Links between your Practice profile and Practices across the workspace now stand out. Group and practice footers have a gray band and an outline button that turns dark on hover, focus and press.
- A practice group's description now looks like a practice's why it matters, in the same text color and column width.
- In your Practice profile, the Practice group heading of All practice groups has an (i) that explains what a practice group is.
- A practice's introduction now sets why it matters at the size of its caption and guide. Labels in its picture no longer grow past that text in a wide panel.
- Every practice in a table, a list or a card's head is now a small gray pill with its group's icon before the name.
  Where the page does not know the group, the pill holds the name alone.
  On your Practice profile, a practice group's page is headed like the group in All practice groups, its icon and name in its color.
  A practice's page is headed by its gray pill with the group's icon.
- The Observations tab of a practice has a filter bar: search by words, work such as #15, or problem, and select an outcome. Open observation on a review now filters the tab to that work and opens the observation, with no second copy above the history.
- The Practice profile loads faster when much of your work has been reviewed. Your overview, standings and the feedback on your practice pages no longer wait on a separate check for each observation.
- Your Practice profile counts practices without a standing as one: No standing yet. Practices that did not apply and practices not yet reviewed share one fold, and Practices across the workspace names its gray part the same way. A practice's or group's own panel says No standing yet as its folded row does, with why behind the label and "Not enough to compare yet" beside it.
- The list of reviews on your Practice profile and the feedback on your practice pages load faster.
- A review's practices no longer read "Ready: everything it reads was captured" before anything was captured. They read Queued until capture decides whether each one is ready or withheld, and a scan's practices read Running once a worker captures their first file.
- The practice reviews list and a work item's review trace load faster in workspaces with many reviews.
- Each practice in a review now starts from only the sources it declares, such as the change, the description or the review discussion. It can cite only those, the code change and the repository. Practices that declare the same sources share their opening, so a model provider can reuse more of each review from its prompt cache. The pull request handoff practice now also reads the linked issues that its criteria already mention.
- On a practice, one short line under the Feedback, Observations and Guide tabs now says what the open tab holds. The tabs no longer repeat their name as a heading, so each one starts with its content.
- A standing and its trend now stand side by side without a "Standing:" or "Trend:" prefix, with a little more space between them. A trend's sentence first says what it compares: your latest reviewed work with the work before it, in the last 90 days.
- Sparse issue and pull-request updates preserve stored counts and discussion locks when those inputs are omitted. Merge-request sync also preserves values that GitLab cannot return.
- Hephaestus now considers conversation feedback independently of comments on the reviewed work.
- The landing page, About page and introduction now describe practice feedback as it works. The examples show where work needs attention and a concrete next step. Slack channel messages are described as used only with each member's permission.
- In Practice reviews, the queue's "See all 7" link now reads "See all": it opens reviews by status, which need not match the queue's figures. The queue's (i) no longer gives the pace or the number of workers, since no list opens them.
- When an admin views a developer's feedback on a piece of work as that developer, the page no longer tells them to respond to the feedback. They can only read it there.
- The shipped Prometheus alert rules now cover pull-based deployment. A new group, `hephaestus-pull-deploy`, warns when every reconcile run of a host fails for 15 minutes, for example because the release's chart refuses the host's values, when a host finishes no run for 40 minutes, when no host reports the reconciler's metrics, and when a host runs tooling that no apply recorded. Load the group only where Prometheus scrapes a host that runs the reconciler.
- Pull-based deployment no longer fills the host's disk with old images. After each apply, the host removes the images that neither the running nor the previous release uses, so a rollback to the previous release still needs no download. Before it pulls a release, the host checks the free space for Docker's data and refuses the apply below 10 GiB, after first removing those unused images. A rollback whose images are already on the host is never refused. The new `hephaestus_deploy_free_bytes` metric lets you warn earlier. Set the optional `HEPHAESTUS_MIN_FREE_GIB` in `reconcile.env` to change the threshold.
- The admin Problems list includes recorded Problems from accepted and ended results. Its filters no longer silently restrict the list to open Problems.
- Deleting a recurring check now asks first and names the check, because you cannot undo it.
- A redelivered comment edit, review dismissal, thread resolution or review comment deletion no longer adds a second entry to a developer's activity.
- The web client and development tools use updated transitive dependencies.
  No configuration change is required.
- Each release now carries its signed release attestation as `release-vX.Y.Z.intoto.jsonl`, so you can check the image lock and every image digest without GitHub's attestation store. The release image lock page gives the command.
- Practice lists now move rows to the intended position when you reorder them with the keyboard.
- After an update, a page that was already open reloads once instead of failing to open the next page. If the reload does not help, the page shows its usual error instead of reloading again.
- Separator dots in the status line of review details and in the Practice profile's latest review chip now sit centered next to icons and chips.
- You can now remove your last passkey in User settings after you verify a passkey and turn off personal admin protection. Removing it also deletes your recovery codes and signs you out of your other sessions. Admin access that your instance or a workspace protects with passkeys stays locked until you add and verify a new passkey. Your last passkey stays while personal protection is on or recovery is active.
- A webhook delivered again, or late after newer changes, no longer starts a second practice review or posts the same feedback twice. It also no longer brings back older text. This covers pull and merge requests, issues, comments, reviews, Outline documents and Slack message edits. A dismissed review stays dismissed, and a reopened issue or merge request stays open.
- When you request a review, **View requested review** stays available after the toast closes. You can open it from your Practice profile or the admin Practice reviews page, even before results appear. The original review keeps its own status.
- When a practice review moves to a new attempt, for example after its worker stopped, the sandbox of the old attempt is now removed within a minute. Before, it kept running until its own deadline, held sandbox capacity that a new review could not use, and its late output was discarded.
- The research datasets page now follows the instance’s confirmation policy. It no longer asks for a passkey when additional confirmation is disabled. Loading or failed policy reads no longer imply that confirmation is required or waived. The server still checks every export, check and dataset update.
- A research removal check that runs while an account is erased, or while removals are recorded, no longer links the erased account to its participant key again. It also no longer reopens a removal that was already recorded. The key and the owed removal stay listed until the researchers' removal is recorded or the dataset is closed. The reason and date that were recorded first stay.
- The sentence for feedback whose clean run started over now reads "back to none of 3 clean in a row", in the words of the card's own progress line, instead of "back to 0 of 3 clean".
- What a practice review records about your work is now called an observation instead of a result, in the web app, the Chrome extension, Hephaestus's answers and the docs. For example, practice reviews have an **Observations** tab, the extension lists **Your observations**, and an outdated one is marked **Historical observation**. What a review proposed before Hephaestus checked it is a candidate observation: a practice script's run now says **Returned a candidate observation**, and refused ones are reported as withheld candidate observations.
- A review whose model provider rejects its credentials now fails with that provider error instead of stopping as if its attempt had ended. Only the gateway's own refusal of an attempt that no longer runs stops the review.
- A review attempt that was cancelled or requeued can no longer record its late result over the attempt that replaced it. Its runner now stops at its next model call of the review conversation, and a worker that is offered the requeued review stops its own earlier attempt first. Hephaestus replies are no longer restarted when the clocks of the server and the worker differ, because the reply lease now uses the database clock.
- Practice reviews no longer lose practices when several practices start at the same time. Before, some practices of such a review could end without a result, and the review showed as partial.
- A practice review whose sandbox cannot prepare its workspace now runs again within the job's retry limit instead of failing at once, because no model call has run yet. The worker log names the failure and its exit code, and after the last attempt the job keeps the initializer's exit code and the last lines of its log, with known credential formats masked, for the operator. A review that fails before its sandbox starts now also logs the stage, the cause and the exception types, and a failed repository operation is named as such instead of as an unclassified cause.
- Each practice review that a worker runs now holds a lease, which the worker renews with its heartbeat. When a worker stops, the server requeues its reviews once their leases expire. After the server starts, and after its checks stalled, it waits one heartbeat interval before it requeues anything, so a worker that stalled with the database keeps its reviews. The upgrade to 0.95.0 recovers a running review without a lease as a drain, without spending a retry. Follow **Workers no longer connect to the server** in [this release's migration guide](https://github.com/hephaestus-build/Hephaestus/blob/main/MIGRATION.md).
- A review of your work no longer offers Open the original or Request review in its header. The work line at the top links to the original, a rule separates the header from the practices, and another review is requested from Reviews of your work.
- A review of your work no longer lists the feedback it gave above its practices. Each piece of feedback stays reachable from its observation in the practice.
- A review of your work now lists only the practices it reached. The What we noticed tab is gone, and an old link to it opens the practices. Each row's Observation column holds the Open observation link.
- In a review of your work, Open observation looks like every row's own link: right-aligned with its arrow, lit while you point at the row, and without a visible "Observation" column heading (a screen reader still hears it).
- Reviews of your work and a review's header now tag a scheduled or backfilled review as Scheduled or Backfilled, as they tag a requested one.
- Practice reviews no longer receive a garbled instruction about when a practice does not apply.
- A review whose job still waits, for capacity, for room for its sandbox, for the workspace's AI budget or for a retry, now reads Queued instead of Running everywhere: the review list and its status filter, the review's header and history, the overview counts and a developer's own reviews.
- A practice review that is retried after a preparation or infrastructure failure now runs again. Before, the retry failed whenever the first attempt had withheld a practice before it ran, and the review ended as failed. A practice withheld before it ran keeps its reason across the retry.
- In a review of your work, a press anywhere on a practice's row now opens its observation, as Open observation does. The link stays the way in for a keyboard.
- A practice review sandbox uses about 50 MiB less memory while the review runs.
- A review's place among the reviews of its work now reads "Review 2 of 3", with a stack icon, in Reviews of your work, whatever its filters keep, and in the review's header. The first review of a work reviewed more than once says "Review 1 of 2".
- The tabs on Review settings now sit inside their track like the other tabs in the app. On a narrow screen, a tab that wraps no longer covers the section below.
- On Kubernetes, a practice review now waits in the queue while the sandbox quota has no room for its sandbox, for example while Hephaestus's sandboxes hold it, instead of being started into a refusal that used up its retries.
- The filters of Reviews of your work now work and look like those of the admin Reviews tab: Work and Status as chips that take several values, Sort for newest or oldest first, Reset, and a line that counts the matching reviews. The timeframe stays the segmented range. The own reviews list accepts several kinds and statuses and an order for this.
- In Reviews of your work, each row's link now reads "See the reviewed practices", which is what the review shows.
- While earlier reviews load, placeholder rows now continue the table under its columns.
- Reviews of your work no longer links the feedback a review gave in each row. The feedback stays reachable from its observation.
- In Reviews of your work, the button in each row now reads "Request another review", since the work already has one.
- In Reviews of your work, Request another review and Track this work are icon buttons of one design and size, each named in a tooltip and explained in one line above the table. Request another review appears only on a work's latest review, also under a filter or with the oldest first.
- In Reviews of your work, the timeframe is now a segmented control (Last 7 days, Last 30 days, Last 90 days, All time) on the right of the filter bar, beside the count of matching reviews.
- In Reviews of your work, a work with more than one review offers Track, which narrows the list to every review of that work. A Status filter narrows the list to running, completed, partial, failed or cancelled reviews.
- In Reviews of your work, What it saw now counts the practices a review recorded and each outcome, such as 8 practices · 5 met · 2 not met · 1 does not apply, and says nothing else.
- A logged stack trace now starts with its root cause, so a failure wrapped many times, as at startup, still shows what started it within the trace length limit.
- In the admin Practice reviews tables, the explanation of the row actions now shows each button's icon in front of Track, Trace and Request review, so you can see which button does what.
- The worker metric for orphaned sandboxes now counts each removed sandbox once, with `resource="sandbox"`, instead of its containers and networks separately. A practice review whose sandbox cleanup fails now counts once, under the step `remove sandbox`, instead of once for each Docker step that failed.
- `SANDBOX_API_PORT=0` now lets the worker bind a free port for its sandbox gateway. Review sandboxes and the Hephaestus host then dial the port that was bound. A fixed port, 8081 by default, works as before.
- The Helm chart now ranks its Pods: the roles, PostgreSQL and NATS first, then Hephaestus's sandboxes, then review sandboxes. When a node runs short of memory, Kubernetes now stops a review, which runs again, before it touches Hephaestus or the database. The chart creates three PriorityClasses for this, so the account that installs or upgrades the chart needs permission to create PriorityClasses. On a shared cluster without that permission, set `priorityClasses.create=false` and name three existing classes.
- The scheduled GitHub and GitLab syncs now sync at most four workspaces at the same time, so they no longer take all database connections of the server, and pages and API requests no longer wait while they run. With many workspaces, a scheduled sync takes longer to finish.
- The server's background tasks no longer wait behind a long one. Before, a long task such as an Outline catch-up delayed the others, including the heartbeat that keeps a running sync alive.
- User settings now ask you to verify a passkey before you add another passkey, remove one, change protection or create new recovery codes, and say why each of those waits. Adding a passkey says beforehand that it turns on personal admin protection and signs out your other sessions. When a confirmation expires during a change, the page tells you to verify again. New recovery codes can be copied in one step. You can now disconnect a Slack or Outline account even when GitHub or GitLab is your only sign-in method; that last sign-in method stays protected, and the page suggests connecting another sign-in account first. Links at the top of user settings lead to account security, passkeys, preferences, research participation and your data. Account security now comes first, with connected accounts, passkeys and active sessions together. Your AI choice, connected accounts and research participation no longer wait for, or disappear with, your other preferences.
- Feedback and Hephaestus's replies lead with the answer, explain technical terms in plain words, and leave out Hephaestus's internal terms.
- The server now stops within seconds during an upgrade instead of waiting 20 seconds for open live streams; browsers reconnect to the new server and catch up.
  A stopping worker now waits for its whole drain, running conversation turns included, before it closes its database connections. Before, the drain phase ended after a fixed 6 minutes.
  The Helm chart gives the server 45 seconds to stop instead of 35.
- The sidebar section "Your practices" now opens and closes its pages like the admin sections. The Practice profile is the first page under it.
- While you type in a field, Cmd+B or Ctrl+B no longer opens or closes the sidebar, so the field keeps the keys. For example, on a Mac, Ctrl+B moves the cursor back one character. To see the shortcut, point to or move focus to the sidebar button.
- A stop reported by Slack while Hephaestus streams an answer now stops its work on that answer too. Queued follow-up questions keep their place.

  Feedback from an interrupted answer keeps its recorded delivery uncertainty when Slack later finishes or rejects the reply.

- Hephaestus explains when it is not set up to answer in Slack instead of leaving your message unanswered.
- In your Slack settings, each workspace's channel-message switch now stays unavailable until its own change is saved, even when you change another workspace in the meantime. Workspaces you are not changing stay available.
- Slack preferences now show a placeholder shaped like a workspace’s settings while they load.
- A research opt-out that a person gave in the Slack App Home before version 0.81 applies again.
  Since 0.81, Hephaestus read research consent only from the person's account and ignored these opt-outs.
  The upgrade adds each one to the research decisions of the linked account. A decision that the account made later still counts.
  Where the opt-out is now the latest decision, research stops using that person's data, and the next removal list of a released research dataset can name them.
  If your instance runs a research program, Hephaestus asks that person the research question again.
- In a Slack thread with Hephaestus, Slack now shows that Hephaestus works, with a **Stop** control that stops only the answer in progress. It works also before Hephaestus writes its first words, and questions that wait after it keep their place. Hephaestus stops soon after, not always at once. To show the control, apply the current Slack app manifest, which subscribes the app to `agent_session_stopped` and needs no new OAuth scope. Until then, developers stop Hephaestus in the app as before.
- The upgrade to 0.95.0 stops every runtime role before migration. For later schema-compatible rollouts on the `small` profile, conversations keep running. The new worker starts beside the old one and opens its conversation host's command channel before the old worker drains. The old worker drains until its running reviews finish or its configured drain timeout ends. A conversation turn's sandbox now requests less CPU, so both workers fit on the profile's node during the upgrade. `small-16gib` still stops the worker first, because two workers do not fit in 16 GiB.

  A question that waits in the queue for three minutes can end with a message that asks you to try again. This limit follows the question across worker restarts. A follow-up stays queued while its conversation has a running answer. An unready worker leaves questions for a ready worker, without spending an attempt.

  The update gives existing queued questions a fresh wait to start.

- A standing that changed now says whose standing it is.
  The practice groups table and the weekly digest say "The group is now at Mixed feedback for you.".
  They no longer say "The group moved to Mixed feedback.".
  A practice's row in its group says "Your standing is now Going well after !425.".
- A push to a pull request no longer removes it from your standing for practices that review only when the pull request opens or becomes ready. Its last review keeps counting until a newer review of the work decides the practice again.
- In Practice reviews, "Started by" now shows a requester's face and name, as the Developer column in Results does.
- A review that already started, such as one a worker restart put back or one whose feedback is still being written, now runs before reviews that have not started. Before, it waited behind every review queued ahead of it, and its feedback arrived late.
- Protects local Storybook development previews from cross-origin messages and unauthorized story edits. Published static Storybooks remain available.
- The group headings on the Activity page, such as "Review requested", now use the same weight as every other subsection heading.
- The dialog that deletes a survey now names the survey.
- On the day the clocks change, the integration overview shows the right next scheduled sync, also for a sync schedule that runs in the repeated hour.
- Tracking a work in Reviews of your work keeps its name in the Tracking bar when another filter leaves none of its reviews, instead of showing a loading placeholder.
- When you delete a workspace or erase a person's data, the text you enter to confirm may now have spaces around it, as it already could when you remove a Slack channel or turn off silent mode. All four confirmations now ask you to "Enter" the text.
- Hephaestus no longer records an observation that rests on a source its practice does not read. For example, a practice that reads only the code change cannot cite the pull request discussion. The review shows such an observation as not recorded.
- The agent images and the development tooling now use undici 7.30.1 and 8.12.2, which fix a denial-of-service security advisory in stream error handling.
- When Hephaestus cannot be reached, for example while it restarts, the web app no longer treats you as signed out or as lacking access. The header says "Hephaestus is not reachable right now" and offers Try again. It also picks your session up again by itself once the server answers. Pages show their error page with Retry instead of the visitor's page or a redirect away from workspace administration. A server that does not answer within 10 seconds counts as unreachable.
- A practice whose review settings name events or a role that its kind of work does not offer is no longer selected for reviews. Before, it was withheld on every review, so every review showed as partial. Its page in practice administration now says that Hephaestus does not run it, and asks you to change its review settings.
- When Hephaestus refuses to migrate a database at startup, the log now says why and what to do. For example, a database from before v0.77.4 names the baseline synchronization runbook again.
- AI usage reports now name practice reviews in the run type column. These rows were blank before. Reports for earlier months keep their existing run type names.
- Keyboard focus is now clearly visible in light and dark mode.
- The webhook receiver's health check no longer waits on NATS: it reads only the state of the NATS connection, so it stays fast while the broker's disk is slow. Every publish now ends before GitHub and GitLab stop waiting, and the receiver still answers `503` instead of accepting a delivery it has not stored.

  Failed GitHub deliveries are now redelivered for up to 80 minutes after the first failure, with growing gaps between attempts, instead of three times in the next 30 minutes. A redelivery run sends at most 5 requests a second, stops after 5 refusals in a row or after 5 minutes, and leaves the rest for the next run, so two runs never redeliver the same events. When the receiver fails redeliveries in a row, a run only probes it with 3 redeliveries, so the other events keep their attempts until it takes deliveries again. Keep the NATS store on storage that a database or container runtime does not saturate: the broker writes every delivery to disk before it acknowledges it.

- The review page now explains every reason a practice was not reviewed: evidence that could not be captured, a role that nobody or several people hold, work or a person outside your review scope, an inactive workspace, an unconfirmed record of copied data, and a candidate observation that failed a check. Before, the page showed the raw reason code.
- On Kubernetes, the worker may now read events and the resource quota in the sandbox namespace. It needs both to tell that the sandbox quota refused a review's Pod, so that the review waits for room instead of failing.
- On the workspace Members page, making someone an owner or lowering your own role now asks first. If you cancel, the focus goes back to that member's Role menu. Admins who are not owners no longer see the Owner role, which only an owner can give.
- When you create a GitLab workspace, the URL slug that you enter now changes to lowercase, and spaces and underscores change to hyphens. For example, "My Team" becomes "my-team" and is no longer refused.
- The workspace switcher no longer shows a workspace's name twice when its account login is the same. Screen readers hear the workspace once, including when the sidebar is collapsed to icons. When you have no workspace yet, the collapsed **No workspace** and **Create workspace** buttons keep their names too.
- The web app, the browser extension, and the agent image now use Zod 4.6.6, which fixes a security advisory in how schema validation checks size limits on lists, maps, and sets.

## 0.94.7

### Patch Changes

- The practice review overview no longer reports missing comments or finished reviews when only their timing is unavailable. Comment timing covers feedback posted without approval.
- Review evidence on a pull request or merge request now names the captured file that each quoted line of the change was checked against. Before, a citation of one changed file could name another changed file as its source, although its quote was checked against the right file.
- When a review's time limit or a stall stops its public review before it is written, Hephaestus now composes the feedback once more in a new attempt from the same admitted results, instead of ending the review without it. Such reviews take one more sandbox run, so they can finish later and cost more. The existing retry limit still applies, and the new attempt does not guarantee that feedback is written. Each feedback request also asks for no more output than its turn has left.
- Private feedback reviews can now read recent feedback already delivered to the same developer, and conversation feedback still waiting for them, on each private destination open for that practice. This restores the context needed to avoid repeating guidance or to replace a queued concern. Earlier words still count as said after their claim became outdated, but only feedback whose claim still holds can show that nothing has changed since. Withdrawn words are excluded, and unavailable history is distinguished from an empty history.
- A review that continues its feedback composition in a new attempt no longer fails at once. Before, the new attempt stopped with exit 42 before any model call, so its feedback was never composed. When the agent cannot use its task, the server log now says that the task was missing, unreadable, from another version or invalid. It no longer always tells you to rebuild the agent image.
- A practice review no longer assesses a practice whose saved settings do not fit the work, such as an older pull request practice about the author that is set to review on a submitted review. Hephaestus now withholds that practice and says why, and the other practices in the review still run. A workspace admin can correct the practice's Review on or About settings.
- When a review's time limit or a stall stops private feedback after some of it is prepared, the next attempt now writes private feedback for the practices that are still undecided, instead of dropping them. Prepared practice-page cards and conversation notes stay as they are and are not written again, and a practice-page card that was already prepared still uses the page's room. A review whose private feedback was already complete no longer reports private feedback as not recovered.
- When a practice review's AI model sends its result in a form that Hephaestus does not accept, the correction it gets back now contains only the result fields that Hephaestus reads. It also names the facts that the model must copy from its original answer. Before, the correction could repeat the field that was not accepted, so a corrected result could still be refused.
- Review instructions now consistently require the quoted evidence used to support an observation.
- Practice reviews show total time from request to completion separately from the latest attempt. Continued reviews no longer count earlier work as queue time or present incomplete timing samples as whole-review measurements.
- Practice reviews of a pull request or merge request now see which capture rule left out the comment that a reply links to: a recorded Hephaestus delivery, or the Hephaestus marker in its words. A practice review of a conversation now names the participant it is about. Practice reviews are also asked to keep a premise that the evidence leaves open as an open question.
- A review stopped by the sandbox time limit can now continue unfinished private feedback from its original admitted inputs. It uses the same review and the existing retry and retention limits.
- Practice reviews give each model call only the work time that remains. Long streamed review calls no longer stop at the proxy's fixed 10-minute limit; existing connection and idle limits still apply. Calls made after the review's time ends are refused before reaching the provider. Results can still be uploaded during their existing grace period.

  Streaming responses keep one request thread in charge of status, headers and bytes. A stream that ends after reporting usage keeps that usage, and traces distinguish a typed stream timeout from other failures.

- A practice review no longer loops on a citation of a changed line that names the line's side but no source. Such a citation is checked against the change and stored when its quote is that changed line; otherwise the review gets a line of the change it can cite.
- Feedback that a workspace admin withdrew while it was still waiting to be delivered now reads "Ready, then withdrawn" in the practice review lists and on its sheet. Before, it still read as ready for the next conversation, the practice pages or the work, although it is not delivered while the withdrawal stands. Feedback withdrawn after delivery keeps its delivery record and now also shows that it was withdrawn in the Feedback list.

## 0.94.6

### Patch Changes

- When a review runs out of time or stalls while it writes private practice feedback, or its worker stops before that feedback is written, Hephaestus now tries again in a new attempt from the review's original inputs instead of dropping that feedback. A new attempt composes the feedback on the work only if none was accepted, and private feedback only until any of it is prepared. Feedback that was already accepted is kept and is not prepared again.
- Two reviews of the same work no longer both post their feedback to the same person when each was written before the other appeared. Feedback on the work is sent only while the feedback already there for that person is unchanged since it was written. If that feedback changes while the review is still writing, the review writes again from it. If it changes later, for example while the feedback awaits approval, the feedback is withheld with its reason, and you can request a new review of the work. While an earlier comment for that person on the same work may have appeared but was never confirmed, no new feedback for them is posted there, and feedback that awaits approval stays waiting. On the earlier feedback, a workspace admin can choose Check delivery to ask the provider again without posting anything. This also works for withdrawn feedback: a comment that the check finds is then retracted.
- A queued or running review no longer shows "Nothing to process" under **Execution** while its attempt is still working. The badge now appears only when the attempt has ended. **Request another review** on a finished review becomes available again once no review of that work is queued or running, without reloading the page.
- Restarting the application server during a scheduled sync now asks that sync to stop as shutdown begins, while open requests and live updates still drain. Before, an open live-update stream could delay the request until the request drain timed out, which left the sync less of the shutdown time to stop and record that it was cancelled.

## 0.94.5

### Patch Changes

- Feedback that a workspace admin withdrew no longer appears in a developer's own reviews and results, where it offered a response that was then refused and linked to comments that no longer carry it. If the admin restores it, it returns with the developer's earlier response, and its links open only the comments that still carry it. Admins still see the withdrawn feedback and its history.
- Practice reviews notice parent issue progress when tracked child issues close, reopen, or move. Observations for superseded issue and pull request evidence stay in history instead of appearing current. Incomplete child inventories remain distinct from provider-reported progress.

  A later author push does not retire observations about an unchanged submitted review.

- The admin trace, the developer's own reviews and the scan report no longer say that a partial review stopped or did not finish. A partial review can run to the end and still leave a practice without a result, so these views now state only what its results cover. The trace names the recorded reason, which still says when a review ran out of time, and marks the Results stage. The developer's reviews show _Partial_ instead of _Did not finish_. A review that failed or was cancelled still says that it stopped.
- When Hephaestus writes its review on a pull request or merge request, it now reads the whole file that each concern cites, with that file's complete section of the change, within its size limits. Before, it saw only the quoted lines of that code. A file is shown only when it matches the code captured for the review.
- Restarting the application server during a scheduled sync now gives that sync up to the shutdown timeout (`SHUTDOWN_TIMEOUT`) to stop before the database closes. A sync that reaches its next checkpoint in that time records that it was cancelled, and the scheduled run releases its lock only after its workspace syncs have stopped. A provider error during that time is recorded as a failure. A sync that does not stop in time stays marked as running until it is reaped as abandoned, and its lock expires on its own.

## 0.94.4

### Patch Changes

- Open pull requests, merge requests and issues that Hephaestus already knew about now show up in a workspace that starts monitoring their repository. Before, opening one in the review panel or asking for a review said the work was not found until it changed again. Existing workspaces catch up on their next regular sync. Nothing is reviewed or sent automatically for older work, and work the workspace cannot access stays hidden.
- GitLab line feedback about several lines now opens one thread on that whole range in the merge request diff, instead of a thread on its last line only. When GitLab cannot place feedback on the diff, or the feedback is about a whole file, it now opens a thread on the merge request overview, so the author can reply and resolve it. Feedback that was already posted on its last line stays in place and is not posted again.
- Withdrawn feedback on a GitLab merge request line or overview thread is now replaced in that same thread with a withdrawal notice. Before, only the summary comment was corrected and the line feedback stayed visible. Replies and resolution on the thread are kept.
- A partial review no longer says it ended early when it ran to the end and only some practices produced no result. The review sheet now says that its results and feedback cover only the practices it reviewed, and its history still names why the review is partial.
- A review no longer says "Practice script did not finish" for a practice that Hephaestus never ran. This covers a practice that does not apply to the work, and a practice whose evidence was not ready. The upgrade removes this entry from an earlier review only where the review's retained capture record proves that the practice was left out. Other earlier entries stay as they are.
- Withdrawn feedback no longer shows as retracted when copies of it may still be on the pull or merge request. The feedback sheet says how many copies may still be there and shows the provider's error. When the provider did not confirm a removal, admins can retry the withdrawal without restoring the feedback first. The withdrawal, its reason and the developer's answer stay as they were.
- Admins can again estimate and create a review batch for pull or merge requests from past work. The request no longer fails with "Use the scan API to review a repository." Repository reviews still use the scan.
- When a practice review refuses a met result because it has not read enough of the work, the review is now told which file lines are still unread and given a read that covers them. Before, it was told to read the whole file again. When a single line is too long for the read tool, the review is told that the file cannot be covered by reading.
- Follow-up practice reviews can read the line and file comments that Hephaestus already delivered on the same work. This gives the review the earlier advice even when the provider's captured discussion omits it. Retracted notes and notes without permission to read their text are excluded.
- Practice reviews can use complete captured evidence from their initial context without a redundant read.
  An omitted or partly read source still needs a complete read when a result depends on it.
- The test profile keeps scheduled server maintenance idle, so tests own the work they start.

## 0.94.3

### Patch Changes

- Practice feedback now guides error-handling fixes toward safe caller errors and protected diagnostics. Suggested changes must preserve security and privacy.
- A GitLab merge request that becomes ready before GitLab has worked out its diff now gets its review once the diff is known. Before, Hephaestus dropped that review without notice. If the merge request changes before then (a new commit, target branch, title, description or linked issue), Hephaestus does not review the old state. A later change can start a new review.

  A `/hephaestus review` comment on a merge request asks for a review again. The same people who can request a review on the work page can use it: the author, an assignee, or a workspace admin. It checks the same settings and limits. If GitLab sends the comment more than once, Hephaestus starts at most one review. A comment asks for a review only when the merge request's diff is available. If GitLab has not worked out the diff yet, request the review again later.

- A review's **Practice scripts** section now shows each practice's review calls, or says **Not recorded** for older reviews instead of showing none. A built-in review whose result the evidence check refused now says that it had not read the evidence it needed, instead of saying that the model answered in the wrong format.
- Public feedback on a pull request or merge request is no longer withheld as a whole when one of its practices has feedback turned off. That practice is still reviewed and its result is recorded, but it no longer becomes part of the public feedback. Feedback from practices that are on can now be prepared and sent. If a practice is turned off while feedback is being prepared, that feedback is still stopped before it is sent.
- A practice review now gets its full number of attempts to correct a result that was refused for its evidence. Each such refusal was counted twice, so the review gave up on the practice after half the allowed attempts.
- Upgrades give the server time to finish database migrations before failed startup probes mark it unhealthy. A ready server is accepted immediately, and the deployment timeout and normal health checks remain in force.

## 0.94.2

### Patch Changes

- Practices limited to work that is ready for review now run for eligible pull request and merge request events. Feedback on that work is no longer withheld because the review and delivery checks use different draft states. Results and feedback no longer stay hidden solely because a contributor has never signed in. Privacy choices and account restrictions still apply, including through disconnected identity links.
- GitLab line notes now require the matching reviewed diff. If that diff is missing or unreadable, those notes are not posted and can be retried. The link fallback remains for file anchors, lines absent from the reviewed diff, and positions that GitLab rejects.
- A GitHub workspace that monitored the same repository twice starts its sync on startup again and runs practice reviews again. The upgrade merges the two monitors into the earlier one. A repository renamed while its webhook was missed, or whose name changed only in letter case, keeps its monitor, synced data and review settings, and no longer stops the workspace's startup sync. If the two monitors have different repository paths or different review settings, the upgrade stops and names both, so no path or setting is discarded.
- A practice review that failed or was cancelled without results no longer says that its results still stand. When a review has no results or feedback to show, they read "None available" instead of "None". The full reviewed version moved to the review's Technical section, where you can copy it.
- A review no longer fails for every practice when one practice reads a source that this version cannot capture for the reviewed work. That practice is withheld with a reason that says how to fix it, and the other practices are reviewed. If no assigned practice can be captured, the review stops before any AI model runs.

## 0.94.1

### Patch Changes

- GitHub repository sync can continue from issue comments to pull requests when comment pagination crosses database transactions.
- Instance administrators can open an active workspace’s administration without joining it. Its settings and navigation stay scoped to that workspace; member pages and read-only user views keep their existing access limits.

## 0.94.0

### Minor Changes

- People have one account across connected identities and workspaces. Roster records can exist before sign-in. AI and external-feedback choices apply across your workspaces.
- Operator review views withhold result text and evidence when source access can no longer be verified. The review’s outcome, practice, work and delivery history remain visible. Result summaries can be null in the operator API when this text is unavailable.

  **Operators:** External clients of the operator review API must handle unavailable result summaries. The bundled interface handles this state. No manual database change is required.

- Practice reviews record one result per practice: Met, Not met, Does not apply or Could not determine. Not met results list problems, each with its own severity and evidence.

  Your earlier reviews stay readable after the upgrade when you still have access to their sources. They are labelled as unverified history and do not count as current proof until a new review runs.

  **Operators:** This release changes the database, practice scripts and API together. Follow the migration guide to test a restore and prepare custom scripts before the outage.

- Practice scripts can decide from captured records, ask a review model, or call the models assigned to the practice. Every script uses the same result contract and evidence checks. A script failure creates no claim about the work and never falls back to the built-in script. Direct model calls follow the developer's AI choice and the review's stricter model tier. Operators can inspect script execution, model use and cost for each practice.
- Saving a practice definition creates a fixed practice version. The editor separates Review on, Applies when, About, Reviewed by and Feedback mode. Renaming a practice or moving it between groups keeps its results current. Off stops feedback at every destination while eligible reviews can still record results. Choose People or Nobody under Reviewed by to prevent automated review of a practice.
- You can scan repositories on their monitored default branch with the same workspace practices that review changes. Start a scan through a repository schedule or the workspace scans API, then open its report in Scans. Scan reports distinguish files reviewed, reused results, withheld work and work not reviewed, and you can export a report as SARIF. An incomplete scan does not claim that problems were fixed or files disappeared.
- Feedback responses keep resolution and usefulness separate. A disagreement does not change the result by itself. Admins can mark results incorrect or accepted, and remove those marks. An accepted mark removes the result from open-problem lists without changing its outcome or removing an incorrect mark.
- Practice reviews require a matching runtime 7 agent image for incremental Problem drafts.

  **Operators:** If you pin a custom agent image, update it with the application to an image that implements runtime contract 7. Verified release locks already select the matching application and agent images. Practice inputs and candidates remain on script contract 3.

### Patch Changes

- Review progress explains that practice checks finish before results are recorded, so a running review with no results does not imply that no checks are taking place.
- Practice reviews that try to cite generated preparation now point back to captured evidence instead of reporting a missing repository file.

  Public review summaries now focus on guidance that is not already covered by inline notes.

- Practice reviews can read the pinned commit history when their permitted evidence includes pull request details and code changes. Reviews that only need pull request details continue without preparing a repository, and commit words remain subject to contributor consent.
- Practice feedback is shorter and uses natural evidence references. Comments focus on the concern and next action without internal labels or repeated explanations.
- Concurrent first sign-ins through a new provider instance now succeed and share one provider registration.
- Problems and evidence quoted from the work's own title, description or conversation no longer show a captured file name as their location. The passage keeps its source and its quote, and only code passages show a file and lines.
- A feedback sheet's Based on list now names each result once. When feedback rests on a whole result and on problems of the same result, the result shows a single time, with the whole result and each problem listed under it. Screen readers now announce each problem link by its visible text followed by the result it belongs to.
- The practice profile now opens with your feedback directly under its header. The separate Going well section is gone. The header's standing ring still counts the practices that are going well, and each practice's results stay where they were. The practice group table again lists every group your workspace shows to developers, including a group with nothing to review yet, and never a group that your workspace hides. A group's panel shows the group's own description again.
- Generated-path settings now load and save for the correct repository, including when repository names are unavailable. Editing or clearing one repository keeps the others unchanged.
- Practice result details no longer reveal descriptive problem identifiers when access to their evidence is denied.
- Historical review jobs no longer block completed reviews from finishing processing.
- Practice reviews can build and correct individual problems before submitting their complete evidenced result. Problems become visible only after the complete result passes admission.
- Correcting a review’s evidence fields no longer turns an unused optional question list into a request for a question. Undecided results still require the question the evidence leaves open, and Not met results still require their recorded problems.
- Practice reviews now evaluate up to three practices at once, so slow model responses leave more time to cover the selected practices. Completed results remain available when the review deadline stops unfinished work. Operators can set `PRACTICE_REVIEW_PRACTICE_CONCURRENCY` from 1 to 32 to balance review time and resource use. Scan reviews remain serial.
- Preview deployments can clone staging databases before or after the practice review upgrade. They pause review work and feedback delivery and remove staging credentials before startup.
- Coolify previews bind management endpoints to loopback so generated container hostnames do not prevent startup.
- Coolify previews start with dynamically assigned private ports for the database and review worker connection.
- Operators can enable fresh GitLab reviews for one approved pull request preview with a separately isolated worker. Preview execution stays off by default, cloned review work is stopped, and only the clone database and raw API receive random private host bindings.
- Review traces retain which specific problems a piece of feedback is based on, alongside the results that recorded them.
- In Practice reviews, problems now open where you find them. A problem opens from the Problems list, from its result, from a trace and from a scan report, and its result opens from the problem. Back returns you to where you were. A feedback sheet links the results and problems it was written from. A review's result counts open the matching results, and **View problems** lists its problems. A trace lists each result's problems with their severity. A practice whose script already ran no longer says it runs next. Quoted evidence from a merge request or pull request is now labelled as the reviewed work.
- Generated-path settings stay usable with many repositories. Each repository is one line that opens to its patterns. A search finds one by name or item ID, and **Show more repositories** loads the rest. Unsaved patterns stay put while you search or close a line. Removed repositories and items with no repository record are marked as such, and a removed one cannot be saved. Selected repositories in the review scope stay listed and counted even when removed. The scans list filters by status and by repository, and its empty state opens the repository schedule directly.
- Practice reviews resolve evidence paths automatically and explain how to correct invalid citations. Exact quotation checks still apply.
- Upgrades retain multiple historical results for the same review, practice and work, with their feedback and evidence.
  The review explains when its historical results are ambiguous. No single result is selected as its answer.
  Privacy erasure includes every retained result and its feedback when they contain a contributor's copied work.

  Custom practices linked to the bundled catalog keep their positive phrase during upgrade.
  Swift concurrency review instructions name `DispatchQueue` consistently.

  Upgrades can convert more historical practice scripts while keeping customized criteria.

- Feedback links already posted on pull requests and issues continue to open your review history after the practice model upgrade. A pull request's history also includes your results from reviews of that pull request.
- Workspace settings now stop new automatic or requested practice reviews when their start option is off. Reviews of unchanged pull requests, merge requests and provider reviews can start from recorded work activity without losing their exact version.
- Review traces distinguish returned worker invocations from reviews still awaiting server finalization, so that wait is no longer shown as worker running time.
- Reviews can continue with available descriptions and discussions when a repository cannot be fetched.
  Practices that require its diff or tree are withheld with a source availability reason.
  Preparation failure logs include exception types and their cause chain without private exception messages.
- When a workspace setting keeps a review from starting, the reason now says that the workspace’s settings did not allow it, instead of naming an unspecified check.
- Read large reviews in one results table, filter by outcome, and expand each result's problems. Feedback retains its full basis when a filter hides some results. Result, problem and feedback counts open the matching records, and results link back to their feedback.

  Work history now includes requested reviews. Active reviews show results recorded so far and distinguish usage that has not been recorded yet. Feedback titles identify the developer and destination without repeating or exposing its text.

- Dedicated workers and webhook receivers start correctly when practice reviews are enabled.
- Scans keep readable results with a visible Retry when a refresh fails, withdraw results when access is refused, and keep a cancellation tied to the scan you cancelled.
- Review trace metadata keeps the selected model and exact practice version, including when transcript ownership permits only a summary.
- Practice reviews recognize evidence already supplied in captured records and accept supported additive regressions. Valid repository citations can anchor line notes. Suppressed notes no longer hide independent notes, and private feedback failures preserve the finished public review.

  Concurrent practice reviews use only each practice’s own supplied evidence and reads to decide whether it inspected the change.

## 0.93.5

### Patch Changes

- On a phone, the custom range calendar on activity pages now fits on the screen. Its months scroll inside it, and Apply stays in view, so you can apply a range without scrolling the page to find the button.

## 0.93.4

### Patch Changes

- The Teams page in workspace administration no longer clears your teams and closes an open label picker when a refresh fails for a reason that can pass. It keeps them on screen, says that teams could not be refreshed, and offers Retry. If you lose access to the teams, the page stops showing them and shows them again only after a new read succeeds.
- Webhook backlog metrics now count the deployment's current consumer names without including older names or another deployment whose name starts with the same prefix. Unconsumed current consumers remain visible. No stored messages or consumers are removed.
- The instance's public activity setting no longer shows an old answer and an active switch when you lose access to it. It says that you do not have access and shows the switch again only after a new read succeeds. If a refresh fails for a reason that can pass, the last setting stays, with a note that it may be out of date and a Retry.
- On the Login providers page, turning a provider on or off no longer closes another provider's open edit form or discards what you typed. A save that you sent from a form you have since closed no longer closes the form that is open now, or keeps you from saving it. When you lose access to the provider list, an open edit form and Delete confirmation close and do not come back by themselves, and a Delete confirmation always names the provider as the latest list shows it. A provider you are still adding keeps your entries.
- Source-control management closes its forms and hides cached connection details when workspace access is refused. A temporary refresh failure keeps your drafts and monitored repositories available.
- When an admin loses access to the instance settings, the admin pages stop showing the silent mode banner, its reason and who turned it on, and the silent mode controls. They show the refusal instead, and show the settings again only after a new read succeeds. During a temporary outage, the last known state, the banner and Turn on silent mode stay available, and Turn off still waits for the current settings.
- Slack settings no longer close a channel you are adding, or other open Slack controls, when the Slack connection briefly fails to load again. The failure appears with Retry, and the open work stays in place. If you lose access to the connection, its controls and sync activity disappear at once and do not return until it loads again.

## 0.93.3

### Patch Changes

- Connected accounts in User settings now offers each GitLab or Outline instance that you have not connected yet. If you connected GitLab.com, you can still connect your organization's own GitLab from there. If you connected one Outline, you can still connect another.
- On the source-control page, retrying after the connection could not load now says that the workspace has no connection when none is found, instead of reporting that its sync status could not load.
- In instance administration, the Workspaces list now stays visible when a refresh fails, with a note and a Retry button. If you lose access to the list, the workspaces disappear at once and the page says that you do not have access, instead of asking you to reload.
- On the Outline integration page, a collection's Remove confirmation now closes when you lose access to the mirrored collections, and it does not come back by itself. It always names the collection and document count from the latest list. If the mirrored collections cannot be refreshed, the last list stays visible with a note and a Retry button.
- API and webhook requests now return a service-unavailable response when their backend route is absent, instead of the web application page.
- On the source-control page, losing access to the connection now closes an open Stop and clears its repository and token forms, and a later outage does not bring them back. When the monitored repositories cannot refresh for a moment, the list and an open Stop stay, with a warning that they may be out of date and a Retry. While the list cannot be read at all, Add waits for it, and a repository path you already typed is kept for when it reads again.
- The Timeline's team and repository filters no longer offer options after access to them is refused, and a later temporary failure does not bring them back. During a temporary outage, the filters keep their last options beside the failure and offer Retry. The timeline itself stays visible, and a filter chosen in the address can still be cleared.
- The bundled reverse proxy now uses Traefik 3.7.15, which fixes the Go HTTP/2, byte-range and TLS vulnerabilities tracked for the previous image. The temporary security exceptions for that image are removed.

## 0.93.2

### Patch Changes

- Workspace activity loads faster when it reads contributors’ first contribution dates across a long activity history.
- The reference deployment no longer publishes direct host ports for the webapp, application server, or PostgreSQL.
  Web traffic uses the reverse proxy, and internal services use the Docker network.

  Apply the update during a maintenance window after draining writers.
  Compose recreates the affected containers, including PostgreSQL.

- Pages stop retrying access-denied and not-found problem responses. Cached information is removed after that refusal, and a later temporary error cannot restore it. Connection failures and busy-server responses retain their retry budgets.

## 0.93.1

### Patch Changes

- When the Users page cannot read any accounts, it now says why. A refused read explains that you do not have access and no longer suggests reloading. A temporary outage offers Retry and shows the accounts once they load.
- Stopping a GitLab project now lasts until you explicitly add it again. Responses from earlier syncs cannot restart ingestion or advance the resumed project's sync state.
- Empty GitHub and GitLab repositories finish commit sync without a false failure or skipped sync. Commit sync also reads reachable history when the configured default branch is no longer present.
- Repository monitoring confirmations explain when mirrored work is erased and that practice reviews and feedback can remain. Stopped GitLab projects stay stopped until you add them again.
- Integration job details now retain the first incomplete operation when a sync finishes with warnings, so workspace administrators can see which phase needs attention.
- The instance overview now says when its release and configuration readiness cards could not refresh. During a temporary outage, each card keeps its last answer with a notice that it may be out of date, and offers Retry. If access is refused, the card hides that answer and does not show it again until a later read succeeds.
- The public activity page settings no longer keep showing hidden contributors, the hidden people count, or the settings themselves after access to them is refused. An open publishing confirmation closes too, and it does not come back when the settings load again. During a temporary outage, the settings and hidden contributors stay visible with a notice that they may be out of date, and offer Retry.
- When adding a monitored repository fails, the path you entered stays in the field, so you can try again without typing it again. The field clears once the repository is added.
- Release publication can resume failed image tag promotion after the release becomes immutable. Retrying verifies the published evidence and host qualification records without replacing release assets.

  Only the newest published stable release can move image tags. An older retry cannot replace the tags of a newer release.

- The Slack channel settings now keep your monitored channels and their actions when Slack cannot list channels to add. That failure appears in the Add channel dialog with Retry, and you can still paste a channel link or ID. If access to the monitored channels is refused, the page says so, closes any open channel dialog, and does not bring it back when the channels load again. If a refresh fails after the channels loaded, they stay visible with a notice and Retry. While a channel is being added, activated or removed, its dialog stays open with your entry until the request finishes, unless access to the channels is refused.
- When an integration page cannot refresh its sync state or job history after they loaded, it keeps showing the last results, with your search and any open job details. A notice says they may be out of date and offers Retry. If access was refused, the old results stay hidden until a later read succeeds.

## 0.93.0

### Minor Changes

- Audit text and GitHub project options now retain their supplied text. Typed JSON data uses the application's configured Jackson 3 mapper.

  **Operators:** Stop all replicas of the server, worker, and webhook runtime roles before this database migration. Verify a database backup first. Restart all roles on the new release together. Previously structured audit values become JSON-text Strings in person-data exports. Downgrades require restoration of the verified backup. Follow the native Hibernate JSON cutover procedure in the operator documentation.

- Operator review views withhold observation text and evidence when source access can no longer be verified. The review’s outcome, practice, work and delivery history remain visible. Observation summaries are optional in the operator API when this text is unavailable.

  **Operators:** External clients of the operator review API must handle unavailable observation summaries. The bundled interface handles this state. No manual database change is required.

- Public activity pages now show a person's contributions by repository and a timeline with links to their public work. Repository and activity filters keep the same public visibility and privacy choices as the people table.
- Workspace admins can inspect observed review phase counts and durations from retained job output. Missing facts stay unknown, and diagnostics disappear when output expires or is erased.
- Unverified usage no longer gains a confirmed cost when model rates are added. Usage measurements and missing prices are tracked separately, and budget notices now explain both causes without assigning a combined count to each cap. Historical costs are retained; historical unpriced usage without a verification decision stays unpriced and continues to affect current-month caps.

  **Operators:** Use the [stopped-writer upgrade procedure](https://docs.hephaestus.build/admin/native-hibernate-json-cutover) for this accounting cutover. Do not mix runtime-role versions: an older repricer does not honor measurement verification.

### Patch Changes

- Treating an account as automation, or counting it as a person again, now finishes for the workspace and account you changed, even if you open someone else or another workspace before it saves. The notification names the account and its workspace, and only that account shows as saving.
- Hiding a person from Workspace activity no longer closes another person you opened while the change was saving, or the same person in another workspace. The notification and its Undo name the person you hid and the workspace you hid them in, and a failed hide says whom it was for.
- The People table on Workspace activity stays when it cannot refresh. You see a warning that it may be out of date, with a Retry. If you lose access to it, those people no longer come back after a later connection problem.
- Activity timelines now say when they could not refresh. The work already shown stays, with a warning that it may be out of date and a Retry. If you lose access to a timeline, its work no longer comes back after a later connection problem.
- Admin member, team, and label changes keep their updates and failure notices with the workspace where you submitted them, even after you switch workspaces. A failed visibility change no longer overwrites later updates.
- Audit logs keep the events and settings changes already shown when a refresh or the next page fails, and offer a retry beside them. When access to an audit log is refused, its rows, names, count, export and any open detail disappear and stay away until the log can be read again. Switching workspace closes the previous workspace's open audit detail, and changing an audit filter keeps your place on the page.
- The workspace members table and the instance users table show placeholder rows under their columns while they load, instead of a spinner and a count of zero.
- The Users page keeps the accounts it already loaded when loading more fails, says when a search is incomplete, and loads the rest only when you select Retry. When access to the account list is refused, the page also removes the loaded count and closes any open role change or sign-out confirmation.
- The Users page shows an account's updated role and available actions after an instance admin changes the role.
- Unsaved changes to a workspace's AI model assignments now survive a failed refresh. The assignments stay on screen with a warning and a Retry that repeats only the read that failed. If you no longer have access, the page says so instead of showing the assignments.
- Practice review campaigns and recurring sweeps now use the requesting workspace's review settings when several workspaces monitor the same repository.
- Cancelled reviews retain the model usage already recorded for their attempt. Cost stays unknown when usage or a price is unavailable.
- Unsaved edits in the instance catalog editors are no longer lost without warning. If a background refresh fails, your draft stays open with a Retry. If you no longer have access, the editor says so instead of showing the practice or group. Accepting a Hephaestus update for a practice with unsaved changes now asks first. If you cancel, your draft and your field choices stay in place.
- Feedback for a conversation with Heph is prepared only when an available Mentor model respects the developer's AI choice. Feedback on the work and on practice pages remains available independently.
- Delivery recovery no longer marks already delivered feedback or a newer pending attempt as failed, or overwrites its current comment.
- Renaming a GitHub account leaves repository paths and URLs from other integrations unchanged.
- A GitHub check failure is no longer lost when another check event is processed at the same time.
- GitHub issue dependency sync updates the correct issues and preserves unrelated relationships when provider issue IDs overlap with local database IDs.
- GitHub issue blocking relationships stay with GitHub repositories when another integration uses the same repository path.
- Stopping GitHub’s initial sync between repositories or while waiting for rate limits now records it as canceled and keeps the last successful sync time unchanged, while retaining completed progress.
- GitHub lifecycle sync jobs now report warnings when a repository sync is incomplete. This applies to full workspace syncs and individual repository refreshes.
- GitHub sub-issues resolve their parent in the correct integration, even when another provider has a repository with the same path and issue number. Synchronization also removes a stored parent from another provider when it cannot resolve a readable GitHub parent reference.
- Commits from GitHub pushes are recorded on the correct GitHub repository even when repository IDs overlap with another integration.
- GitHub sub-issue synchronization stays on GitHub repositories when another integration has the same repository path, so summaries remain on the correct work and synchronization can continue.
- Issue and pull request updates from GitHub stay with the correct GitHub repository when another integration uses the same repository path.
- GitLab hierarchy syncs continue through readable items and later pages while preserving stored parent links for items whose hierarchy is unreadable. Stale parent links clear only after the full listing succeeds. Hierarchy syncs also retry the first page after a rate-limit wait. Scheduled and manual syncs report incomplete hierarchy reads as warnings.
- Stopping GitLab’s initial sync between repositories now records it as canceled and keeps the last successful sync time unchanged, while retaining the progress already completed.
- Initial GitLab syncs show warnings when discovery, required setup, or a data phase reports an incomplete result. Failed phase timestamps stay unchanged, while completed phases retain their progress.
- GitLab issue parent links use the reported project and GitLab instance, even when another project or instance has the same issue number. If the reported parent is unavailable locally, sync preserves the stored link, continues through readable siblings, and reports an incomplete hierarchy read.
- GitLab updates received through shared webhooks use the configured GitLab repository when another integration uses the same repository path.
- Image scans stop registry subject lookups after two minutes. An unavailable lookup still fails the scan and blocks publication.
- A review can deliver its feedback on the work while it still runs when copied history is not eligible for recovery. Erasure checks still apply, and a replacement writer still requires complete retained inputs.

  Earlier review records retain their delivery facts when their words cannot be safely copied. Trusted history stays available, and erasure checks protect people quoted by earlier reviews.

- Open review traces update as observations and feedback arrive. They show the final result-processing state without a reload and stop refreshing once that review settles.
- Practice administrators can edit static-analysis scripts without an external editor download. An editor error can be retried without losing the form draft.
- Heph usage no longer stays understated when the proxy records more prompt or output tokens without recording fewer in the other total.
- Opening the full chat from the Heph panel while Heph is still answering keeps the answer coming. It finishes on the full chat page, where you can stop it or try again, without sending your question twice.
- In operator review, evidence may be unavailable when its history cannot be verified in one read. Observation rows, counts, order, and outcomes stay visible. Independent observations retain their authorized summaries and evidence.
- Disconnecting a GitHub token connection no longer leaves a repository monitored when an administrator adds it at the same time.
- Practice reviews avoid unnecessary follow-up model calls after recording a practice, while preserving corrections to refused reports.
- Operators can distinguish preparation failures in reviewed work, source access, pinned revisions and input collection without exposing exception text. Jobs retain the classified reason for the failed attempt, while retry behavior stays unchanged.
- Workspace settings now tell a saved public activity choice apart from a page that is confirmed public. The page's address shows only when the page is confirmed public, a page that is on but not confirmed says so without guessing why, and saving says the settings were saved.
- When a public activity page cannot be reached, a person or activity panel opened by a direct link now offers Retry instead of remaining in a loading state.
- Reviews on the work can proceed when earlier feedback text is unavailable. Its recorded state remains visible without restoring withheld words or treating them as prior advice.
- Reviews distinguish a supported response to earlier advice from a choice the work already made. Recognition can still explain a useful clarification, reasoned decline, or initial choice.
- Reviews now recover their final processing status when feedback on the work was settled before the review finished. Recovery keeps the original public reference and preserves failures in private feedback composition.
- Practice review lists show when retained rows may be out of date and offer Retry for the failed read. Reads that refuse access hide the previous rows. Empty reviews no longer promise results as each practice runs.
- Feedback on reviewed work can arrive once its complete review is accepted, while feedback for your practice pages and conversations finishes independently. Accepted reviews keep their original decision through retries; quiet and approval decisions do not start another writer.
- The GitHub source-control settings now state when the personal access token expiry is not available for the connection. They tell workspace administrators to check the token in GitHub and replace it on the same page if it has expired or been revoked.
- Temporary Git checkouts are removed more reliably after snapshot capture or restoration because their fetches no longer start background maintenance.
- Source checks use fewer database reads for cited Slack messages and Outline documents. Current access and consent checks still apply.
- Review feeds keep refused feedback hidden until a new authorized read succeeds. A temporary refresh failure keeps loaded feedback and response drafts in place, with a warning and Retry.
- Webhook errors now use standard problem responses with the same HTTP status codes and coarse reasons.
  Errors on the shared webhook route no longer expose request read exception details.
- Workspace members list even when the team filter cannot load. The team filter shows its own error with a retry, and a team chosen in the address keeps narrowing the members until the team list loads.
- Practice setup keeps your unsaved work when a background refresh fails. A practice you are editing or creating, and a group you are naming, stay open, and the editor offers a Retry. If you no longer have access, the editor says so instead of showing the practice. A practice, catalog practice or catalog group that cannot load the first time now shows the error and a Retry instead of loading forever.
- Editing a workspace's own AI provider or model no longer loses your changes when the list fails to refresh. The form stays open with a warning and a Retry that reads only what failed. If you lose access, the form closes and does not come back with the old values once access returns.
- Automatic reviews of shared repositories now use each monitoring workspace's settings. Review occasions stay with the connected repository, including when repositories on different provider servers have the same name.
- Switching workspaces while a change on Workspace settings is still saving no longer affects the workspace you switch to. The public activity page setting, a person shown in activity again, and an open publishing confirmation stay with the workspace where you made the change. The next workspace's controls are not shown as busy. The notification for the change names the workspace it was made in.

## 0.92.2

### Patch Changes

- Activity keeps zero counts visible without repeating empty plots, so a category’s timeline is easier to reach on a small screen. Nonempty charts keep their shared scale and dates, and every week remains available in the table. Weekly table dates remain readable while you scroll through the counts.
- Activity keeps each repository path visible while you scroll across its counts. Long paths wrap in a bounded column so repositories with similar names remain distinguishable on a small screen.
- Activity marks retained repository counts while a newly selected time range loads. The counts stay visible until the new range arrives.
- Activity tables use the available drawer width for week dates and repository paths while keeping the first column visible when figures scroll.
- Activity charts and tables now label UTC weeks accurately when a custom range starts or ends on a Monday in your time zone. Every count stays in its original week, including activity near the range boundary.
- Going back from a nested drawer opened through a link keeps keyboard focus in the drawer beneath it. Drawers opened directly enter one level at a time; opening details from inside a drawer still returns focus to the control that opened them.
- Error-handling reviews assess the available failure signal and whether required work is left unfinished. Preserved failure results and source-established safe fallbacks do not require every operation to expose detailed exception information.

  Existing workspaces can review and accept the catalogue update in **Practice setup → Review updates**. Local customizations and earlier observations stay in place.

- GitLab synchronization reliably records discussion reviews, requests for changes, and issue and merge request comments. Replaying an unchanged request for changes no longer rewrites its stored update time.
- A queued practice review of linked issue changes can review the latest issue content when it changes again before the review starts. The follow-up keeps the original event’s deadline and checks current review preferences and supported practices again.
- Failed review preparation preserves known file and database failure types in its safe diagnostics. Retry limits and eligibility are unchanged; earlier failures without a retained cause remain unclassified.
- A person opened on a public activity page now shows their published totals as the same tiles members see, with their weekly contributions as bars, their provider profile beside their name, and the exact weekly counts still listed below.
- Practice review tab totals refresh while you keep the page open, so they stay current as reviews record observations and feedback.
- Practice reviews avoid an extra byte-for-byte copy of sibling repository checkouts when the filesystem supports moving them into the review folder. The same files, history and refs remain available. When that move is unsupported, the existing copy path is used.
- The worker in the Compose stack accepts the optional `BPL_JVM_HEAD_ROOM` setting. Use it to keep a percentage of the worker's container memory out of the Java memory that the image calculates at startup. If you do not set it, nothing changes.

## 0.92.1

### Patch Changes

- Practice reviews avoid redundant database writes while preparing copied evidence. New people and repositories remain recorded immediately, and evidence erasure safeguards remain in force.

## 0.92.0

### Minor Changes

- Workspace admins can use the admin API to trace a practice review from its trigger through observations and delivery, inspect the current queue, review timing and model usage, and read recorded work and practice versions. Shared filters and counts agree across these reads, including reviews that finished after a merge.

  Missing or deleted work is distinguished from a failed read, reviews waiting before a retry are excluded from the claimable queue, and withheld feedback is no longer reported as a posted comment. Private feedback text, ratings and private response notes remain hidden from workspace admins.

  **Operators:** Clients that read raw job output must use the dedicated observation and feedback endpoints instead. Administrative job responses no longer return raw output; typed review outcomes, timing and usage remain available.

- Practice reviews has four tabs: Overview, Reviews, Observations and Feedback. Shared developer, group, practice and date filters stay as you switch tabs, while each list keeps its own filters. Work without a review appears under **No review started**, with the recorded reason.

  Select a row to open its record, **Track** to narrow related records, or **Trace** to follow its history. Review requests require confirmation and stay disabled while the same work is being reviewed. Lists load progressively, older links still open the matching record, and loading, errors and completed reviews update without losing the selected scope.

- Workspace admins can follow the history of a review, observation, piece of feedback or reviewed work in one trace. It shows what started the review, where time was spent, which observations supported feedback, recorded delivery checks and outcomes, and where the path stopped or still waits.

  Filters, a legend and links to each record help explain corrections, disputes and later work that resolved feedback. Private feedback text, ratings and private response notes remain hidden. The trace and its record sheets support narrow screens, keyboard navigation and browser history.

- The Practice profile opens directly on all open feedback. Each card separates why feedback was raised, the next step, the reviewed work that supports it, and your response. Its timeline distinguishes earlier evidence from the clean work that can resolve it, and response and rating controls explain what they do.

  Practice details open on Feedback, standings explain the work they rest on, and practices with no applicable or observed work fold into labelled rows. Links between your profile and Practices across the workspace preserve where you came from. Loading, empty states, touch explanations, keyboard focus and narrow-screen tables are clearer.

- Practices switched off for a workspace leave its members’ Practice profiles and Practices across the workspace, including their standings and feedback cards. Groups with no practice being reviewed no longer look like missing results.

  Practice setup and admin views keep the historical observations and feedback. Turning a practice off does not erase those records.

- The Practice reviews overview separates the current queue from the selected review period. Choose Today, 7, 30 or 90 days, or All time; the overview retains that choice within the tab.

  Review, observation and feedback counts open exactly the matching records. Delivery is grouped by channel and withholding reason, and practices with many undecided or non-applicable observations are easier to inspect. Review time shows the median of whole reviews, with a proportional stage breakdown. Live queue updates pause in hidden tabs and stop when no review can progress.

- The Practice profile overview response's top-level `holdingUp` and `reviewedWork` fields are deprecated. Both fields continue to carry their full calculated values, so existing clients keep working. A future removal will follow the published deprecation policy. The separate reviewed-work counts in standing and practice-group responses remain supported.

### Patch Changes

- Dark mode separates panels, nested panels and cards more clearly from the content behind them. Borders around cards, tables and panels are easier to see. The application’s light theme is unchanged.

  Product illustrations have been refreshed to match the shipped theme.

- Detail panels use consistent layering across Practice reviews, the Practice profile, activity, the catalogue, surveys and Practice setup. Nested panels remain distinguishable, text stays sharp, and records fit narrow screens.

  Closing panels restores focus and browser history correctly. Slow actions do not reopen or close another panel, and choosing **Keep editing** preserves the current edits without repeating the discard prompt.

- Repositories added to a token-based GitHub workspace no longer take the identifier of a GitLab project with the same name. Sync corrects previously stored mismatches so the repositories appear in the workspace’s lists.
- Workspace reads no longer include work from another integration’s repository with the same name. This applies to Practice reviews, Heph context, past-work campaigns and other reads of monitored repositories.
- Practices across the workspace keeps explanations behind accessible info buttons instead of repeating them beside every figure. Pointer, keyboard and touch users can read what the counts, ranges and colours mean.

  Tables stack on narrow screens. While counts load, tiles and group bars keep their final shape, with an announced loading status and reduced-motion support.

## 0.91.1

### Patch Changes

- In the people table on activity pages, a sort button you reach with the keyboard now scrolls into view beside the pinned names, instead of staying hidden under them after you scroll the table sideways.
- Feedback from a review of a closed issue can now reach that issue while it stays closed and unchanged. If the issue is reopened or edited, the older feedback is still not posted.
- Feedback cards label their linked examples "Seen on" without implying they are your newest reviewed work.
- Practice reviews keep issue references and captured issue counts tied to the reviewed repository, so an issue with the same number in another connected repository cannot replace it. References to other projects retain their target, and unavailable repository identity stays unknown. Existing practice scripts leave ambiguous inventory lookups to manual inspection instead of borrowing another repository's issue.
- Changes to an issue that merged work closes, or to that merged work’s closing references, can now occasion a follow-up check of existing problems. Hephaestus keeps your workspace’s practice-review settings and does not start checks for repeated deliveries, unrelated relationship changes or sync-only discoveries.
- AI usage without reported tokens remains unpriced when model prices change. Streamed usage already received is retained if a client disconnects, and operators can monitor served responses without usage through the `llm.proxy.usage.missing` counter.
- Practice feedback is prepared only for channels that can use it, avoiding repeated page guidance and conversation notes that belong on changed lines.
- In workspace settings, when the list of people hidden from public activity cannot load, the page now says so and offers a retry, instead of looking as if nobody is hidden. The public activity settings stay usable.
- Review lists keep their feedback counts up to date while completed reviews process their results.

## 0.91.0

### Minor Changes

- The practice panel opens with why the practice matters. A picture of the idea follows, with what good work looks like as its caption. The tabs **Observations** and **Feedback** come next, and **Observations** starts with **Where you stand**. A practice with a longer guide shows it in a third tab, **Guide**.

  The group panel drops its tabs: its description, **Where you stand** and its practices show in one column. Heph explains a practice in the same words as its panel. Every Hephaestus default practice ships with a picture and a guide, each with its sources.

  Workspace and instance admins can add a **Visual** and a **Guide** to a practice. Each picture is an SVG file of shapes and text. It can take its colors from the light or dark theme, and show a code token in the app's code font.

  Practice guidance refreshes after workspace edits and catalogue adoption. Removing a guide figure also removes its Markdown image references while keeping code examples.

### Patch Changes

- Activity counts are easier to read on small screens while the People table keeps names visible as you scroll.
- On activity pages, a search that matches no one now says so where you can see it on a narrow screen, instead of off to the side of the people table.
- In the people table on activity pages, names now wrap to a second line instead of being cut after a few letters on small screens, and the weekly trend column has a visible heading.
- The Workspace activity timeline no longer counts everyone in the workspace just to fill its team and repository pickers.
- Practice updates keep decision controls unavailable until the update list refreshes. Accepting and declining each show their own progress.
- Review diagnostics now distinguish source reviews with no evidence receipt from unfinished or incomplete evidence records using counts. The added diagnostic fields contain no identities or evidence content.
- Release signing and verification use Cosign 3.1.3, which rejects legacy signature bundles that could bypass the required signer identity and issuer. Operators should update Cosign on deployment hosts to 3.1.3 or later.
- Feedback previews and rendered notes hide delivery markers correctly when their text uses Windows line endings.
- Practice pictures and guides are now available when an administrator views a workspace member's practice profile.

## 0.90.4

### Patch Changes

- Public practice reviews retain captured reply relationships and line positions as discussion context.
- The security practice standard now distinguishes confidential credentials from public identifiers and shared provider-published keys. Its precomputed leads identify values to inspect without declaring them secret.
- Automatic staging promotion skips an older target when a newer descendant has already passed CI/CD on `main`.

## 0.90.3

### Patch Changes

- Certificate preparation can use TCP for DNS queries when authoritative servers cannot be reached over UDP. The optional setting preserves existing propagation-check settings.
- A practice review whose worker is lost after its observations were admitted can now continue to write the public review on the work, from the original inputs within their one-day eligibility window and the original commits still held by the server's local Git mirror. Practice assessment and private feedback are not repeated; private feedback for such a run is reported as not composed. Reviews admitted without kept inputs, or whose inputs expired, were erased or whose commits are no longer held, still fail as interrupted after admission.
- A public activity page that takes a moment to open now shows the outline of the page instead of a spinner, and a person's figures show their outline while they load.
- Public activity keeps the current figures visible when a refresh temporarily fails, with a retry that stays disabled while the page reloads.
- When Teams cannot load, the page now says so and offers a retry, instead of saying the workspace has no teams.
- Container image tags become available after their signatures and provenance have been verified.

## 0.90.2

### Patch Changes

- Conversation comments on a GitHub pull request now belong to that pull request, even where Hephaestus once also stored the pull request's number as an issue. The next repository sync moves such comments to their pull request without changing the comments themselves, so activity shows them as pull request activity. GitLab issues and merge requests that share a number stay separate.
- A GitHub pull request that Hephaestus first saw through one of its comments now takes on the pull request's own GitHub identity at the next full sync or pull request event, even when that event is older than what is stored. It stays the same pull request in Hephaestus, so its existing comments, reviews and review requests keep their links.
- Operators can prepare the apex and wildcard certificate with DNS-01 before enabling workspace subdomains. Turning workspace routing off keeps that certificate configuration in place.
- Public workspace activity loads more efficiently while preserving privacy choices, contribution totals and first contribution dates.
- Public activity names now open the person’s totals and weekly contributions, with a separate provider profile link. Activity tables use the available page width and keep names and positions visible while the figures scroll on small screens.
- Review details now separate the wait before an attempt from preparation and execution. For retried reviews, the request-to-attempt span includes earlier attempts and retry waits. Active phases show "In progress", and missing phase boundaries show "Not recorded".
- The significant-decisions practice now illustrates minor rationale gaps with persisted fields, consistent with its architectural scope.
- When a canceled sync or backfill is still stopping, admins can check and retry it from the integration pages. The confirmation now reports what the server returned, such as a sync that is still stopping, queued or in progress, instead of always saying that a sync started.

## 0.90.1

### Patch Changes

- Workspace activity looks up where a scope's history starts only for all-time ranges. Last 30 days, 90 days, a year, a custom range and the default range no longer run that lookup.
- Workspace activity loads more efficiently while preserving contribution totals and first contribution dates.
- Local web app startup checks now work with the stock macOS Bash shell.
- Practice update comparisons scroll within their panel on narrow screens, keeping the accept and decline buttons visible.
- Accepting or declining a practice catalogue update now avoids a deadlock with practice adoption in the same workspace.
- Issue reviews can recognize tracked subtasks from synchronized child issues when the provider supplies no complete count. Unknown counts remain unknown, and stored counts are identified as captured records rather than complete provider totals.
- GitHub pull requests identified in issue payloads no longer create issue activity. Activity repair removes incorrect issue lifecycle entries while preserving comments and reviews. GitLab issues and merge requests that share a number remain separate.
- Permission-related scan leads now name matching references to inspect. The permission standard describes missing required usage descriptions without assuming every API crashes.
- Deployments now make the new release's images available before they stop the running worker. If an image pull fails, the running release, worker, and applied record stay unchanged.
- Practice review failures before execution now identify the preparation step and a classified cause when one is known.
  These failure details omit sensitive exception text and leave retry behavior unchanged.
- Promoting the current commit again no longer unnecessarily replaces the database image.
- Issue reviews now distinguish provider sub-issue totals from counts of stored children. Stored counts describe the mirror at capture and may omit other children, even when every stored child is closed. This applies to the issue under review and to linked issues.

## 0.90.0

### Minor Changes

- Workspaces can now use their own subdomains for public activity and signed-in pages. Sign-in, account settings, and the API stay on the instance address. The browser extension also accepts a workspace address.

  Operators can turn on workspace subdomains after they configure DNS-only wildcard records, a DNS-01 wildcard certificate, and exact OAuth callbacks on the instance address. Use the same workspace-subdomain switch and base domain for the server, web app, and proxy. The switch remains off by default. Set `APPLICATION_CLIENT_URL` to the apex app origin before you turn it on.

### Patch Changes

- Error-handling review standards judge severity from a path's source-established role and consequence. An optional or best-effort operation does not automatically count as a major shortfall.
- Public practice reviews no longer receive a suggestion to combine concerns solely because they cite the same lines. Each concern keeps its full standard and evidence.
- Unpublished releases wait for pending release notes to be included in a version.
- Private feedback for practice pages and conversations is prepared promptly after a pull request, merge request or issue review, even while the public comment on the work still awaits reconciliation.
- The notes of a GitHub release now include every change since the previously published stable release. When a version was never published, its changes, upgrade warnings and migration notes appear in the next release that is published.
- Public review feedback can again be compared with the reviewed pull request or merge request after the review's private working files are removed. Feedback whose reviewed commit, base, title or description cannot be confirmed still waits instead of posting.

## 0.89.0

### Minor Changes

- Workspace activity lists everyone with work in the range in one table that you can sort by each count. It sorts by Contributions first: pull requests opened, pull requests reviewed, and issues opened. A sorted table shows each person's position. Choose 30 days, 90 days, 12 months, all time, or a custom range, then pick a team and repositories. The address keeps your view, so you can share it. The page says how far back the history is complete. A **New** badge marks a first contribution in the range. Each figure uses GitHub's or GitLab's own icon and colour. Bot accounts appear apart under Automation, and a workspace admin can treat a machine user account as automation or count it as a person again. Open a person to see their weekly bars, their counts in each repository, and their work. Your own Activity page gets the same ranges and weekly bars, in place of the daily and monthly bars. On GitLab, drawers, popovers and tooltips now use GitLab's colours too.

  **Operators:** Custom activity API clients read the new `kind` field (`PERSON`, `BOT` or `AUTOMATION`) instead of `automation`. The bundled webapp needs no action.

- A workspace that publishes its activity now has a public page that anyone can open without signing in, at the workspace's address. It shows who contributed to the public repositories, in the same table that members see, in GitHub's or GitLab's own words and icons. The page says what it shows and lets people sign in to hide themselves. It asks search engines not to list it unless the workspace allows that.

  Workspace admins turn the page on under **Workspace settings**, after a confirmation that states what becomes public. They can allow search engines, see how many people are hidden, and hide a person who has no account from **Workspace activity**. Instance admins allow public pages under **Instance settings**. The first time a person opens a workspace with a public page, a step asks **Show me** or **Hide me**. **User settings** has the same choice as **Show me on public activity pages**.

- You can publish human contributions to public repositories with separate instance and workspace controls. Public pages default to off on self-hosted instances. People can hide their activity across all public pages, and workspace administrators can honor objections from contributors without an account. Public-page objections remain in force after account deletion or identity disconnection. Anonymous request limits can be adjusted for shared networks. Public pages exclude repositories when access is lost or a successful repository metadata confirmation is more than 48 hours old by default. You can set the visibility limit to match your sync cadence.

  **Operators:** Whole-workspace anonymous access is removed. Take and verify a database backup before upgrade. Public activity pages must be enabled explicitly after the activity history repair is verified. The optional `HEPHAESTUS_PUBLIC_ACTIVITY_ENABLED=true` setting supplies an instance default. Review the public activity administration guide before publication.

- Operators can prepare DNS-only workspace hosts and a Let's Encrypt DNS-01 wildcard certificate. The workspace subdomain switch stays off by default. Keep it off until a later release supports workspace addresses in the web app. DNS credentials stay in read-only files, outside container environment values and release trees.

### Patch Changes

- Workspace activity loads sooner in workspaces with a long activity history while preserving each person’s first contribution date.
- Sorting people by name starts A–Z even when a search has no matches.
- Workspace activity separates People and Timeline into tabs, keeps your scope when switching, and shows two months when choosing a custom range. Contributions now explain which work they include.
- Historical merge reviews distinguish recorded review gates from incomplete decision history. Dated closure remains usable evidence. Unresolved gates and unknown deciding event times retain their own outcomes.
- Practice feedback on Swift changes now judges code in its context. Ending work quietly after a newer search replaces it counts as normal control flow, not a hidden error, but a cancellation that hides a real failure still does not. Artwork that only repeats the title and other text read with it may stay hidden from screen readers. Preview variants that show the same sample in another appearance are no longer treated as copy-paste. A stable state established by a preview's default setup counts as previewed.
- Queued GitLab reviews now preserve the original code range when Hephaestus recorded that range at the time of the request. New commits or a moved target branch no longer substitute a different range. This applies to new review requests with a recorded range. Unknown original ranges and stopped reviews are not recovered or retried.

  Before posting feedback on a merge request, Hephaestus also checks the captured code range against the current recorded range. A changed range withholds feedback. An unknown current range uses the existing bounded retry. This check also applies to prepared reviews requested earlier. Comments and review status are still read when the review runs.

- A practice review no longer fails at once when its evidence is still held by an earlier attempt or a cleanup. It retries within the existing retry limit instead. A review that still cannot start within that limit fails as before.
- Error-handling review standards distinguish defensive checks of values guaranteed by their type or API contract from paths that can fail. Failures from runtime input, responses and stored data remain in scope.
- Reviews of merged pull requests now accept a written account of what was delivered and deferred for the linked issue, such as delivery bullets in the description, without requiring ticked checkboxes. Generic checks such as a passing build, and a bare closing reference, still do not count as an account.
- For models using OpenAI chat completions or the OpenAI Responses adapter, review trace records include adapter call times and the time to receive response headers. Failed and aborted calls retain their timing, including waits for retries within a call. Debug records also distinguish an adapter-reported failure reason from a missing or unreadable reason, and Responses failures name the stream's own failed, incomplete or error ending. Calls through other provider adapters remain untimed and are identifiable from the timed-call count.
- Review feedback on a pull request or merge request stops when its title or description changed after capture. This also applies when the commit stays the same. Feedback waits and retries when it cannot compare the capture with the current work.

  New reviews of an author's current work use the recorded occasion when their capture proves it retained the original admitted work. A newer result for a practice then stands even if an older review finishes later. Prior reviews and captures without that proof keep their existing ordering.

## 0.88.0

### Minor Changes

- Workspace activity can show all repository contributors in one response. Reviews count each pull request once and exclude your own work. Provider bots appear separately. Workspace admins can classify machine user accounts as automation and reset that choice.

  You can open a contributor's weekly counts, type and repository breakdowns, and paged work list.

  **Operators:** Update custom activity API clients. The people aggregate replaces the activity summary and member-list endpoints. The bundled webapp uses the new response.

- Workspace subdomains can use central sign-in and the apex API. The optional `HEPHAESTUS_WORKSPACE_SUBDOMAINS_ENABLED` switch is off by default. Set `HEPHAESTUS_WORKSPACE_SUBDOMAINS_BASE_DOMAIN` before you turn it on. Edge and SPA support must be deployed first.

  Workspace names keep their 3–51 character bounds and now follow DNS label rules. Used names remain reserved after a rename or deletion. Old lowercase workspace paths keep their redirects. Tenant-host apps must fetch a CSRF token before other credentialed requests at startup and after sign-in or sign-out.

  If a login provider's registered callback differs from the configured issuer origin and API prefix, update it to the exact callback shown in instance administration. Existing matching apex callbacks need no change. Before enabling workspace subdomains, turn off GitHub callback wildcard matching. Invalid or reserved workspace names change automatically to a safe address during upgrade. See the [workspace subdomains guide](https://docs.hephaestus.build/admin/workspace-subdomains).

### Patch Changes

- Workspace activity restores missing pull requests, merge requests, reviews, issues, and comments from stored history. Activity recording slows synchronization under load instead of dropping events. GitHub and GitLab backfill check suspicious completed scans against the provider and restart incomplete history once per unresolved gap. Dismissed reviews keep review credit. A repository failure reports a warning without stopping repair of other repositories. Workspace administrators can run the repair through the existing backfill action. Erased people stay erased, and replies to review comments do not count as reviews.
- The "Change dependencies deliberately" standard consistently applies to external dependency declarations and resolutions.
  Its scope includes manifest additions, version changes, and lockfile refreshes.
  Importing or using a library alone does not change that scope.
- Review diagnostics now retain native model-call failure types and HTTP status when available, including in metadata-only archives. Earlier failures remain unexplained when those facts were not recorded.

## 0.87.0

### Minor Changes

- Workers can retain practice review transcripts for 24 hours for investigation. Raw transcripts require complete ownership records for captured sources and copied feedback. Otherwise, workers retain only bounded counts of calls, tokens, tool use and errors, marked as metadata only. Reviews which copy history without complete ownership records retain metadata only.

  Transcripts stay outside the database and web app. Person erasure removes them with the review's folder. Hard kills and failed uploads can leave no transcript.

### Patch Changes

- Practice definitions now count a stated user benefit, such as data that is still there after a restart, as the reason for a stored-data decision. A sufficient approval is no longer set aside because a different reviewer's approval was withdrawn. Previews that hold known sample data in the view are recognised as representative.
  Review the available practice updates in workspace administration before applying them.
- Commit-subject reviews assess whether each subject describes a specific step. They no longer ask for code explanations or use commit-scope hints to assess subject clarity.
- Supported release rescans now check every authenticated image even when archived evidence or another image fails validation. Diagnostics distinguish a refused policy from an unavailable scan, and any failure still fails the overall check.

  Release evidence now includes a signed checksum file that authenticates its SBOM, advisory and policy bytes. Older unsigned archives are reported as unauthenticated without trusting their evidence, while their authenticated images are still scanned against current policy.

- Duplication reviews distinguish repeated maintained logic from independent code that follows the same framework pattern. Structural similarities remain inspection leads rather than requests to introduce unnecessary abstractions.
- Issue practice definitions establish the current request before they judge requested work.
  A brief or vague request is still judged, conflicting current requests stay undecided, and an explicit withdrawal leaves no requested work to judge.
  Historical and closure practices keep their own scope.
  Single-concern issue practice definitions assess the issue itself, without requiring a comparison with sibling issues.
  Review the available practice updates in workspace administration before applying them.

  Issue scope reviews include captured discussion when establishing the current request. Unaccepted proposals do not replace that request.

- Release evidence capture resources when cleanup fails, so later reviews on the same worker thread can start. Keep the original failure and any cleanup errors visible.
- Release vulnerability exceptions now apply only to the exact image they were reviewed for. A reviewed claim that vulnerable Go code is absent can carry over to a rebuilt image only when its Go binaries are byte-for-byte unchanged. Such a claim is still reviewed again when the advisory changes or the exception expires. Verifying an earlier release fails if its stored result relied on an exception for a different image. Release SBOMs now also record a SHA-256 for every file in the image.
- Security checks now recognize that the reviewed launch helpers do not contain the HTTP/2 processing code affected by a newly classified vulnerability. The assessment remains bound to the exact helper files and advisory source.

  The bundled proxy retains a known HTTP/2 CPU denial-of-service risk in ordinary client and server traffic, including cleartext HTTP/2. Disabling the dashboard does not remove this risk. The reviewed vendor images have a temporary security-policy exception until October 16, 2026 at 00:00 UTC, with no automatic renewal. A fixed vendor replacement is tracked in [#2659](https://github.com/hephaestus-build/Hephaestus/issues/2659).

- Reviews of large issues no longer treat unknown child-work counts as proof that a breakdown is missing.
- GitHub sync clears outdated child-issue totals when the provider reports zero. Deleted child issues no longer count toward progress.
- The bundled NATS broker includes Go security fixes while retaining the existing JetStream configuration.
  NATS images now come from `docker.io/synadia/nats-server`; include that repository if you maintain an image allowlist or mirror.
- Issue reviews now account for clarifications in open-issue discussions. When a comment is added, edited or removed, earlier observations stop representing the current request and pending public feedback cannot use the old evidence.
- Practice reviews keep text on each side of an HTML comment separate.
  Template comments can no longer join issue numbers or turn separate words into a placeholder.
- Feedback on reviewed work can compare the code and practice revisions behind current assessments and earlier feedback. Missing revision identities remain unknown.
- Practice reviews avoid unavailable positive-feedback references while preparing summary and line comments.
- When composing feedback, Hephaestus now retains cited evidence explaining what remains undecided or why a practice did not apply.
- Delayed pull request and merge request reviews no longer receive check results from a newer revision. A review sees check results only when they were reported for the revision it reviews.
- Browser session cookies require Secure outside local HTTP E2E tests.
  The server rejects insecure cookies with an HTTPS issuer or a `__Host-` cookie name.
- The bundled reverse proxy now uses Traefik 3.7.14. The web interface image includes updated nginx and OS packages.

  Dashboard-enabled Traefik configurations retain a known CPU-exhaustion risk from malicious Range headers until a fixed vendor image is available. The reference proxy configurations keep the dashboard disabled. The vendor replacement is tracked in #2659.

## 0.86.1

### Patch Changes

- Reviews that receive model replies but record no observations no longer repeat as if the provider never answered. Failed recording remains a failed review with its unreached practices preserved.
- Reviews no longer treat a description that was not captured as a missing description. An unknown description stays unknown. Reviews also distinguish details saved when the review was requested from details read later.
- Worker cleanup, review admission and person erasure no longer remove the same review evidence folder at the same time. Admission still deletes the verified evidence as soon as it is recorded, and cleanup retries a folder that another removal holds on its next pass.
- Practice reviews now distinguish a first observation from a correction with an explicit draft reference. Invalid corrections leave the recorded observation unchanged.
- GitLab practice reviews wait for the merge request's diff range before assessing its code. If GitLab is still preparing it, the original review retries automatically.

  With local Git storage disabled, reviews can still assess captured metadata. Code evidence is recorded as not collected.

- Release validation runs database upgrade and baseline checks with provider and startup checks.
- Heph and the practice pages stay quiet about a practice as already said only when feedback about that practice was delivered on that same channel. When one decision covers concerns about several practices, each practice needs such feedback. A card on the practice pages no longer counts as a mentor conversation, and feedback that was only prepared counts as neither.
- Delayed pull request and merge request reviews keep the title and description saved when the review was accepted. Later status and checks are labelled as current context. Missing saved text remains unknown.
- Reviews on pull requests and merge requests are now written and checked as one whole. Concerns are shown beside their standards, limits and references to earlier feedback. A review reads a strength's complete evidence and standard before acknowledging it. It still decides on every problem: it raises it or deliberately holds it back. Earlier comments on the same work count as a record of what was said, not as proof of the current work or as wording to repeat. Recognition considers whether the same choice was already acknowledged and whether the current evidence adds anything new.
- Practice review preparation now reads a repository's comments, reviews, threads and delivered feedback records in batches. It keeps the same captured evidence without repeating queries for each issue or pull request.
- Build validation prepares GitHub actions sequentially so they do not share concurrent writes to event data. Independent jobs and test shards still run concurrently.
- Retried practice reviews can reclaim sandboxes from recorded earlier attempts before they start. Sandboxes without a matching earlier attempt remain protected.
- Practice reviews can record observations when the selected model supplies unused evidence fields as null, without accepting evidence for the wrong outcome.
- Feedback and observation counts on reviewed work now refresh when review results finish processing. This also works when you open the work after the review finishes.

## 0.86.0

### Minor Changes

- Instance administrators now see where the instance runs and which releases it ran. The **Release** card on the overview names the deployment environment and says when the instance started the running release. **Show release history** lists the last ten releases that the instance started, so an upgrade or a rollback is visible after the fact. Error reports and exported traces carry the same environment and version, and staging errors no longer show as `prod`.

  **Operators:** rename `SENTRY_ENVIRONMENT` to `DEPLOYMENT_ENVIRONMENT` in each environment file. If you send errors to Sentry, update alerts and saved searches that filter on `prod`.

### Patch Changes

- Practice reviews no longer fault a short commit subject that names what it changed because the commit also touched other files. Reviews treat a value that the code reads from storage or settings as unknown, not as its declared default. Feedback on the work no longer presents a formative practice as something to settle before merging.
- A practice review that stops without recording its observation is asked once more, in the same session and within the same budget, to record it from the evidence it already read. If it stops again, the practice stays not reached. A practice that reaches the refusal limit is no longer reported as recorded.
- Queued push, description and linked-work reviews can be replaced by a newer review that covers the same author’s practices on current work. The older review names the replacement and links to its progress. Ready, merge and reviewer reviews retain their own occasions.
- Reviews no longer reuse a diff base from an earlier revision when a provider changes the head without supplying its base. Providers that supply the review’s diff range must provide a paired base before code is captured.
- A pull-based host that already applied its environment's promotion no longer restarts its stacks or stops its worker when another environment is promoted. It still retries its own promotion until it applies, and a new promotion of the release it already runs still applies again.
- Worker containers now retry pending person-erasure and workspace-purge requests for the review evidence they hold, including when the server role runs separately. They also periodically remove ended-attempt evidence after the existing one-hour retention period.

## 0.85.1

### Patch Changes

- Practice reviews of work with a very large evidence capture can record their observations again. Each citation must still name evidence that the review captured.
- Deployments no longer walk every file in the repository caches after a successful ownership migration. New or unmigrated caches still receive the required ownership before application services start.

## 0.85.0

### Minor Changes

- The workspace admin lists of practice reviews, work, observations, and feedback load more rows when you scroll to the end of a list. They no longer show numbered pages. If more rows do not load, the list tells you and you can retry. If the list cannot update, the rows that you have stay on the screen. You can also use **Show more** at the end of a list with the keyboard. A row does not show two times when a new review starts while you scroll.
- Feedback on a pull request, merge request or issue addresses its author's work. Feedback about reviewing stays with the reviewer on their own practice page or in their own conversation, subject to the existing delivery checks.

  **Operators:** API responses that report why feedback was withheld can now contain the reason `PUBLIC_SUBJECT_INELIGIBLE`. If a custom API client rejects unknown enum values, update it to accept this value before you upgrade. The clients bundled with this release already accept this value.

- Practices across the workspace shows every count, however small. A bar shows each part that holds a developer, also a part of one, and each figure shows its typical range as soon as one developer is counted. Before, the page held back a part of one to three developers and a typical range over fewer than seven developers. It still names nobody, but in a small group other members can sometimes tell where a developer stands. The page, the user docs and the TUM privacy notice say so. The page also says that a standing comes from AI review, can be wrong and is not a grade. **Operators:** before you upgrade, update your privacy notice and record a decision for this audience; see the migration guide.

### Patch Changes

- Practice review guidance asks for relevant context around deciding evidence, without requiring unsupported consequences. Its examples cite the facts they describe.
- Worker shutdown settles all active reviews before waiting for container cleanup. Container stops run in parallel within one bounded cleanup period, so a slow stop cannot delay settlement of the other reviews. Interrupted reviews retain their recorded observations and usage.
- Usage accounting keeps cache writes separate from ordinary input and preserves uncertainty when recorded totals disagree.
- Practice reviews declare the complete structure of an observation report, including its required fields and allowed values, and refuse a report that does not match it before anything is recorded. The checks that decide whether a report's evidence, practice and session are accepted are unchanged.
- Source builds resolve shared build dependencies directly from Maven Central while retaining the Gradle Plugin Portal for plugins.
- Closed issue reviews assess outcome accounting only when the issue states a checkable completion condition.
  A broad activity name does not create a separate closure obligation, while a concrete title can state the outcome without a checklist.
- When feedback chooses what to raise on your work, it now has the complete practice standard in view. Practice-page explanations and next steps have separate roles.
- Practice review explanations say why the work does or does not fall under each practice before they describe how it meets or falls short of it. Feedback distinguishes the recorded assessment from what the captured evidence supports.
- Practice reviews now present each practice’s complete standard before recording examples and advisory leads. The recording task uses that standard to qualify the observation, while recorded observations and review limits stay unchanged.
- Pull-based deployments let the running worker drain within the grace period it was started with before replacing its dependencies, also when the new release removes the worker. A failed stop applies nothing and records no release. This applies once a host adopts the updated reconciler.
- The next step on a feedback card and the reason for an observation in the admin view now show their formatting, such as code and links. They no longer show raw Markdown characters such as backticks. Code in feedback text also no longer shows a backtick on each side.
- Reviews on pull requests, merge requests and issues can recognize an evidenced response to earlier advice and useful initial choices, while keeping useful next actions first. A changed result alone does not establish a fix.
- Citation refusals identify the invalid reference and where to find a valid artifact without listing every captured repository file.
- GitHub commit synchronization can recover after empty or unusable provider responses.
- Feedback composition considers each recorded observation together with its evidence and the practice standard, and can withhold a claim that these do not support. Reviews on the work place each acknowledgement once, in the summary or on a line. Recorded observations stay unchanged.
- Default practices distinguish adopted outcome confirmations from generic checks, implementation residue from descriptive artwork, and representative SwiftUI preview values from empty or unknown defaults. Workspaces can adopt the updated practices without changing earlier observations.
- Closed, merged or changed work can still contribute to feedback on your practice pages and in the mentor conversation when its observations remain current and authorized. Withholding a note on the work no longer stops private feedback preparation. Prepared feedback still follows your delivery settings.
- Practice page feedback now uses the supporting work selected after a review records its observations. If that support cannot be read, feedback on the work and in conversation can still be prepared.
- Feedback on a pull request, merge request or issue can now compare against advice Hephaestus already gave on that work after its practices change. That earlier advice shows what was said before. It is not treated as a current claim about the work.
- Reviews on work can take account of feedback delivered while the review was running, without treating that later advice as something the captured work already answered.
- Feedback on pull requests and merge requests can now use complete cited code from the reviewed revision and the relevant cited diff. Files that cannot be shown are identified with the reason.
- Reviews on pull requests, merge requests and issues keep each point in one place. Line notes carry the points about the code at that line, and the summary gives the overall priorities and the asks about the work as a whole. Acknowledgements appear once.
- New feedback delivered on the reviewed work now keeps the revision it reviewed, as feedback awaiting approval already did.
- Public feedback composition records its conversation in the review attempt’s temporary diagnostic storage, like practice measurement and private composition. The record is removed when the attempt is cleaned up; it is not a durable archive.
- Guidance for feedback on a pull request, merge request or issue now asks that each recorded concern be checked against its practice standard and the captured work before it is raised. A concern that this evidence does not support can be left out, and supported concerns stay in the feedback. Recorded observations do not change.
- Bundled practice guidance distinguishes workflow status from product terms in titles. A stated user goal, impact or task context can explain why a change exists without a separate rationale sentence. Existing workspace definitions change only when administrators adopt the update.
- Release and image rescan verification now accepts a vulnerability advisory snapshot up to 48 hours old. Scans still reject older snapshots and snapshots dated in the future.
- When a review on your work chooses which observations to raise, it now has the full standard behind each chosen practice available, including the responses that standard accepts, such as a reasoned decline or a clarification.
- Focused practice reviews can reuse their shared reviewed-work context on supported Responses models while keeping each practice assessment separate.
- Earlier feedback remains available when a later review posts a separate comment on the same work.
- Practice reviews record each practice through one complete observation while preserving evidence validation.
- Practice reviews keep what a change's source shows apart from consequences it does not show, such as erased stored data. The removal of a feature with persisted state is judged from its removed lines as well as its added ones.
- If a finished review returns text the database cannot store, Hephaestus records a terminal failure and retains its recorded usage rather than leaving the review running. The rejected result is not delivered. An invalid transcript is replaced with an omission note.
- Bundled practice guidance now treats a plain issue reference, such as "Related to #12", as linking the change to its issue, including for work that delivers only part of it. A recorded need, such as data that must survive a restart or stay on the device, counts as the reason for a stored-data change without a list of rejected alternatives. Existing workspace definitions change only when administrators adopt the updated defaults.
- Practice reviews accept observations in one structured form. Invalid submissions leave previously recorded evidence unchanged.
- Reviews that run on a separate worker can prepare practice-page feedback from the authorized supporting work. Before this fix, a split deployment left that feedback out.
- Practices across the workspace loads faster in large courses, including reviews that cite earlier observations. Each request checks current access and privacy choices. The page loads its overview and tiles together and shows a loading message if the first read takes a moment.

## 0.84.0

### Minor Changes

- Reviews select useful advice before writing complete comments, and withholding advice as already given requires a recorded prior statement.

### Patch Changes

- Practice feedback retains the original support and revision of earlier delivered feedback. Reviews can distinguish captured advice from a developer’s own notes and from words edited after the capture.
- Recurring practice feedback has a shorter writing guide, with explicit distinctions between listed checks, reported results and earlier advice.
- Each practice is reviewed in its own model session with its complete criteria, under the review's existing shared work budgets. Recording refuses observations addressed to another practice before changing drafts. Private feedback is composed from admitted observations and authorized context in a fresh session.
- Practice reviews use the evidence and qualifications recorded in earlier observations, together with the practice revision used.
- Practice reviews distinguish recorded observations, prior feedback delivery and prepared feedback. Supplied history does not establish a complete chronology of work or communication.
- Reviews preserve available feedback when composition stops early and show that some feedback could not be composed. Delivery recovery no longer reports incomplete composition as successful delivery.
- The "Ship a preview with each new view" practice now judges the sample data and states a preview supplies, instead of guessing what stored defaults hold or what the preview shows when it runs.
- Private feedback receives the applicable practice criteria and recorded qualifications. Earlier feedback remains available in its original records.
- Practice feedback can acknowledge a useful choice without adding new tasks. Recurring feedback focuses on what the work shows without guessing why it happened.
- Practice reviews keep recorded posted feedback out of captured pull request and merge request discussion, even if its marker is removed.
- The work and review lists update as soon as a review you requested starts.
- Handoff reviews now tell checks a reviewer is asked to do, conditions before merge and planned follow-on work apart from unfinished work in the change itself. A request to wait before reviewing still counts as not ready.
- Review results keep code quoted in observations exactly as written, including backslashes before Swift string interpolation. A review whose result cannot be read is recorded as failed instead of completed.
- Practice reviews retain feedback previously published on the work when a newer review replaces it. Guidance that was withdrawn or is no longer current is still withheld.

## 0.83.1

### Patch Changes

- A bug report that names a concrete malfunction or a way to reproduce it, but is still incomplete, is now a minor gap in "State a problem a maintainer can act on". A report that names neither stays a major gap.
- A practice review whose observations were already accepted is no longer run again when its worker stops or is lost before it finishes. It ends as failed with a message that no completed feedback was saved, and its observations stay as recorded.
- Observations link to the comments that carry feedback on your work. If no comment link was recorded, you can open the reviewed work instead. An empty practice Feedback tab explains the two kinds of feedback and lets you open Observations.
- Capture of commit details now uses an indexed lookup for the target commit's file changes, reducing database load during synchronization.
- Practice reviews reserve space for the complete next turn and restore their instructions after compaction. Essential input that cannot fit remains unassessed rather than producing an unsupported observation.
- Reviews of newly opened issues now stop before model execution when the submitted issue snapshot has changed. This avoids reviewing superseded issue content.
- A stopping worker now keeps its sandbox gateway open while it waits for active reviews, so a review can keep making model requests until it finishes or the drain timeout runs out.
- The worker now starts with a larger database connection pool, which leaves room for several reviews to prepare code evidence at the same time. The other roles keep their pool size. Set `HIKARI_MAXIMUM_POOL_SIZE` to choose a different size for the worker.

## 0.83.0

### Minor Changes

- Practice reviews on pull requests, merge requests and issues now contain complete, evidence-bound feedback, with independent line notes where useful. Public reviews use only the captured work and prior public feedback on that same work, and now start from the work's captured title, description, state and linked issues; private practice-page guidance and conversation notes remain separate. Feedback is withheld as a whole when one of its supporting observations cannot be delivered, and failed composition no longer publishes raw observations. Technical syntax in Markdown code, such as generic types and Swift property wrappers, is preserved by comment safety formatting.

### Patch Changes

- The bundled issue practice accepts a clearly stated capability without a separate acceptance checklist or design document. Who benefits and why are useful context, not prerequisites. The bundled handoff practice describes Draft and Ready presentation without implying that the work is complete. Existing workspace practices keep their definitions until an administrator accepts the catalogue update.

  Issue reviews no longer receive the provider's total comment count, which also counts feedback Hephaestus posted and could be mistaken for comments missing from the review. This applies to every new review right away; earlier reviews are not rewritten.

- Review cards show observations with actionable feedback first, so you can read and respond without expanding successful observations. Expanding the card still shows the complete review.
- Practice reviews no longer stall while validating indented multiline evidence quotes. Quotes still have to match captured evidence. Citations beyond the captured change are rejected.
- Feedback posted on the work no longer shows raw comment markers and `<sub>` tags in its rendered view and list previews; its disclosure and settings links read as plain words and links. The source view still shows the text exactly as stored.
- A GitHub App installation with many repositories no longer delays the startup of other workspaces, such as GitLab workspaces. Each GitHub App workspace now brings its monitored repositories up to date while it starts, and records this work in its sync job history.
- On GitLab, practice feedback about specific lines is now posted as a merge request comment that starts with a link to the lines in the reviewed commit, instead of a comment attached to the diff. Review history and admin pages show such feedback as a comment linking to the lines. Before posting each new comment, Hephaestus checks the change's latest synchronized commit; if it differs from the reviewed one, the remaining comments are withheld and the review history says the change was updated first. Comments already posted stay and are still recognized. A push that arrives after this check can still be followed by a comment.
- Hephaestus preserves feedback already posted beside code. A retry creates a note only when the earlier attempt is positively known not to have created it. When a write is unconfirmed, Hephaestus looks for the existing copy without creating another. Prior copies count as delivered only when their author, exact text and required location match. Ordinary fallback notes use their stated file and line rather than a native code anchor. Summary recovery also verifies Hephaestus's own exact comment, so a copied marker cannot mark a review as delivered.
- The bundled practices judge colors, commits, review follow-up and readiness more accurately. Workspaces that adopted them see the corrections as an update to accept or decline.

  - A color is judged by what it resolves to. SwiftUI's standard colors, such as `.green`, count as adapting to light and dark appearance. UIKit's fixed constants, such as `UIColor.green`, and colors built from fixed values still count as fixed. A color your app defines is judged from its definition.
  - When the code changes of a pull request could not be read, Hephaestus skips the commit practices for that review instead of recording an open question. The commit history it reads now holds every commit of the pull request, not only the newest 500.
  - An explicit request to hold the merge counts as an open request, even outside a review thread. Optional advice for later work does not. A thread resolved before the merge, or a draft marked ready, needs no further date.
  - A merge request template's checklist left as supplied no longer counts as saying the work is unfinished. What you write about unfinished work still does.
  - To tell a small chore from a feature, the handoff practice can read the changed lines, not only the file names.
  - On GitLab, an approval keeps the date GitLab itself records for it. Hephaestus no longer claims which commit an approval was given on, since GitLab does not say.

## 0.82.0

### Minor Changes

- Developers can open **Across the workspace** under **Practice profile** in the sidebar. The page shows where the developers in the workspace stand in each practice group. It counts developers and never names one. **You** marks your own part of each bar that shows its parts.

  Each bar counts every developer by the standing that their Practice profile shows now. Thus, your marker always agrees with your profile. A bar shows its parts only when each part holds at least four developers. Thus, each part stands for at least three other developers, whoever reads it, and every reader sees the same bars. A bar is also held back if a comparison with its group, or of the groups together, would single out one to three developers. A held back bar shows at most how many developers it counts, with **Split held back** under it.

  Four figures show your own values beside the typical range of the workspace, from seven developers. They count pieces of work reviewed, practices going well, practices needing attention, and open feedback. **Last 30 days**, **Last 90 days**, or **All time** changes the first three. Open feedback counts what is open now.

  Select a group to see its bar and a bar for each of its practices. To see your own standing, trend, and next step there, select **Open in your Practice profile**.

### Patch Changes

- On your Practice profile, your standing, your trend, and the resolution of feedback by your work count only reviews that run on their own. A review that you request and a Past work campaign still show their results in your reviews. They do not replace the result of an earlier review of the same work. Thus, a review that you request cannot resolve feedback on its own. There is one exception: a practice that no review judged on its own takes its standing from the other reviews, and says so. When a practice reads **Needs attention** but your newest review of it is one you requested that found no problem, its **Observations** tab says that a requested review is evidence only.
- A standing on your Practice profile shows how many pieces of your work it is read from. If fewer than three pieces back it, it says that it is an early read. One problem on your newest piece of work gives the same standing whether one, two, three, or four pieces were reviewed. A trend that waits for more work now gives the correct number of pieces that it still needs.
- To dispute a card on your Practice profile, select **Disagree** and say what is wrong. Workspace admins read your explanation. **Not helpful** no longer offers reasons: **Not accurate** disputed the card, and the other reasons were not recorded. A rating now opens an optional note, and taking back a rating keeps your dispute.
- Feedback on your Practice profile now cites each piece of work by its latest review that ran on its own. A review that you request takes its place only when it finds that the problem is gone. A Past work campaign never takes its place. Before, such a later review could hold back feedback about work that was already judged.
- Heph stays out of a member's workspace navigation until a usable Heph model is configured. Administrators can still open AI models to set it up. Until then, that workspace's setup page asks for your AI choice without Heph speaking, and its choice cards list practice feedback rather than Heph. Your AI choice still applies in all your workspaces.
- On your Practice profile, older reviews load when you scroll to the end of the list. **View earlier reviews** stays for the keyboard. If older reviews cannot load, select **Retry**.
- Your Practice profile keeps its layout while your feedback loads. A response on a feedback card shows "Saving…" only when it takes more than a second, and only on the control that you selected. A link to a practice group that no longer exists shows the same message in every panel.
- Your Practice profile now says that a practice was met across your recent work, where it said that the practice held. The summary now uses the same word as the counts beside it.
- A workspace whose stored credential the server can no longer decrypt no longer stops the other workspaces from starting, receiving events, or syncing, and no longer blocks their manual syncs. The server skips only that workspace and logs which connection needs a replacement credential. A manual sync of that workspace still reports the unreadable credential.
- A feedback card that you mark as addressed or not applicable closes as **Marked by you** on a neutral card. Only a card that your work resolves turns green, and your card says that your next work confirms your answer.

## 0.81.0

### Minor Changes

- Administrators can set how hard a reasoning model thinks. Every model, shared or a workspace's own, has
  a **Reasoning effort** — None, Minimal, Low, Medium, High, Extra high or Max — sent with every call a
  practice review or the mentor makes, or **Provider default**, which sends nothing and leaves the
  provider's own default in place. A model marked as supporting reasoning before keeps the medium effort
  it was already sent. The reasoning tokens a review spends are now recorded with its usage instead of
  reading zero.
- A practice review now reads three more facts from the record, on GitHub and GitLab alike: what the
  checks said about the pull request's head (GitHub's status check rollup, GitLab's head pipeline),
  which issues the provider records as closing candidates for the pull request — including links made in the
  provider's UI that no `#N` in the text names — and review-thread resolution times when available. The
  schema migration that stores them applies automatically.

  **Operators:** GitHub Apps created from an earlier manifest need the `check_suite` and `status`
  event subscriptions added under the app's Permissions & events, and the Checks and Commit statuses
  read permissions if the app predates them; GitLab group webhooks registered by an earlier release
  need Pipeline events enabled, or the hook deleted so it is registered again. Until then the head's
  check state arrives only with the scheduled sync.

  A practice set to **Review before sending** can still deliver feedback to the developer's practice
  pages and Heph, subject to channel rules. Only feedback posted on the work waits for approval.

- Practice reviews can inspect the captured repository and reachable Git history with native tools.
  Binary assets and hidden or vendored source are no longer omitted individually. Snapshots above
  `GIT_MAX_SNAPSHOT_BYTES` are refused whole. The repository is read-only, has no upstream credentials,
  and supports verified historical citations.

  A review now uses one model session for grouped practice checks and feedback composition. It records
  valid observations independently, stages linked issues as citable text, and records per-turn calls,
  tools and refusals. Practice-page feedback requires recurring negative observations across work;
  a single occurrence does not create a card about a recurring lapse.

  Bundled criteria now use a common decision-procedure format and can exclude assessed cells that do
  not apply to the practice. The new **State how to verify the change** practice checks verification
  guidance. Catalog updates do not rewrite workspace-adopted copies.

  Private execution archives are no longer collected. Reviews retain verified citation results rather
  than archives of complete inputs, model requests and session transcripts. Practice reviews always
  use an internal network; internet access remains a Heph-only setting.

  **Operators:** deploy matching server and agent images, remove the retired repository size limits, `SANDBOX_DOCKER_CLI`, `HEPHAESTUS_FABRIC_GC_RETENTION_DAYS` and the execution-capture setting, and review the expanded repository-history scope with your privacy owner before updating installed policies to source contract 1.2.0. Existing policy revisions are not rewritten at startup. The migration guide has the steps.

- A workspace now opens on your **Practice profile**, or on the new **Activity** page where it does not review practices. **Activity** shows what needs you — review requests, and your pull or merge requests returned to you or approved — with the ones waiting on someone else, including requests other reviewers have already covered, folded away; the issues assigned to you; your pull requests, reviews, comments and issues over the last 7 days, 30 days, 90 days or 12 months, each with its own bar chart; and a timeline with one row per pull request or issue, which you can copy as Markdown for a standup or a 1:1. Icons and colours are GitHub's or GitLab's own, and GitLab workspaces now show GitLab's own state colours throughout the app, where some places used GitHub's before. **Workspace activity** replaces the leaderboard: everyone's activity, or one team's, with members listed by name and searchable, and each member one click away. Nothing is scored or ranked anymore — the leaderboard, leagues, league points, XP, levels and the weekly Slack leaderboard digest are gone, and activity is visible only to people with a role in the workspace, never through a public workspace.

  **Operators:** the upgrade deletes league points, XP and the leaderboard and league settings from the database, and a rollback cannot bring them back; take a backup before upgrading, and export that history first if you want to keep it (the migration guide has the commands). Delete `LEADERBOARD_NOTIFICATION_ENABLED`, `LEADERBOARD_SCHEDULE_DAY` and `LEADERBOARD_SCHEDULE_TIME` from your environment.

- Workspace admins can mark an observation as incorrect, with a reason, from its page under **Practice reviews → Observations**, and restore it later with a second reason. An observation marked incorrect stays in the review record and in the developer's review history, labelled with the reason, but no longer counts toward their standing, practice page, Heph's context or new feedback, and any feedback about it that had not reached anyone yet is stopped. No new attempt to post feedback citing it is made, including approved and retried deliveries; while a delivery citing it is in progress the correction asks to be retried, and a comment that attempt had already sent may still arrive, in which case Hephaestus finds it and corrects it like any other. For comments already on a pull request or merge request, Hephaestus tries to add a correction notice to each summary and records the outcome on the observation page: updated, pending, inline comments remaining (these cannot be edited), or unresolved, including when the provider accepted a comment without saying which one it is.
- The practice "Confirm the outcome before closing the issue" now ships as needing human review. It asked
  whether an issue's checklist and sub-issues were finished when the issue was closed, but a review only sees
  the issue as it is later, after boxes may have been ticked, unticked or added, sub-issues finished or
  attached, or the issue reopened and closed again, so it could record a lapse the developer never made or a
  clean close that was not. The instance catalog shows it as needing human review, including where an
  administrator customized it to ask for a review; a customization set to guidance only stays guidance only.
  Every workspace copy recorded as coming from the catalog entry, including an edited one, is no longer
  reviewed from the upgrade on: a review already under way records no new result for it, the upgraded server
  switches it off at startup with the change in the configuration audit log, and it cannot be switched back
  on. If that repair cannot finish, the server's health reports it. A copy made and edited before Hephaestus
  recorded where copies came from has no such record, is treated as the workspace's own and is still
  reviewed. Results recorded before the upgrade stay as they were, and the practice page no longer shows a
  phrase for this practice.

  **Operators:** after upgrading, find workspace practices with the slug `issue-closed-with-unmet-outcome`
  and no recorded source, decide with each workspace whether it is an old catalog copy, and switch those off;
  see the migration guide.

- A Chrome extension shows the practice review of the pull request, merge request or issue you are viewing on GitHub.com or GitLab, including self-hosted GitLab, in the page itself: the comments Hephaestus posted there for you, each a link to the comment, when the work was reviewed, and what the review concluded about your own work. On a repository's list, a row's Hephaestus button previews that work in one line. Asking for a review is confirmed in the extension's own window. On sites you allow, it sends your Hephaestus only the address of the work you open, or of the row you press. It is not yet published in the Chrome Web Store.

  Operators who distribute the extension allow it by listing its extension id in the new optional `HEPHAESTUS_AUTH_BROWSER_EXTENSION_IDS`. Hephaestus now records the address of each comment it posts on a pull request, merge request or issue; comments posted before this release may have none.

  A review requested for work whose repository several workspaces monitor now follows the requesting workspace's own settings. Installed-client sign-in and development account switching also work before an account has accepted the transparency notice; workspace data still requires it.

- Practice observations now distinguish whether a practice was assessed from whether the specified behavior was present and whether that behavior is desirable or undesirable in context. Not applicable and undetermined observations no longer masquerade as presence values. Invalid combinations are rejected instead of silently rewritten, and positive and negative outcomes are derived from presence and assessment. Severity belongs only to negative outcomes.

  **Operators:** This changes the observation API and runtime output contract. Upgrade the server, sandbox runtime and webapp together; update custom consumers to read `assessmentStatus` and nullable `presence`, `assessment` and `severity`, plus the read-only `outcome`. Standing observations expose their descriptive `kind` separately. Back up the database before upgrading. The migration preserves existing outcomes by translating historical absence assessments and stops rather than inventing a severity for an inconsistent historical bad observation. See the migration guide before upgrading.

- Practice reviews of a pull request now read its commits — each commit's subject, body, timestamps and file count, in history order — so feedback about commit messages and commit scope no longer comes back inconclusive because no commit list reached the review. **Operators:** a pull request review now needs the repository checkout for every practice, not only the code practices; an installation that enables `GIT_CHECKOUT_ENABLED` together with `AGENT_ENABLED`, as the install guide requires, needs no change.
- Practice reviews can evaluate a verified empty code-change range under source contract 1.1.0. Each practice still determines whether the work presents an occasion; an empty capture does not automatically produce praise, criticism or a not-applicable observation. Missing, failed and incomplete required captures remain blocked.

  New reviews use the updated source policy. Recorded 1.0.0 evidence retains its original policy and digest; this runtime does not re-derive those historical readiness decisions.

  **Operators:** Pause new reviews before upgrading, then review and explicitly update stored custom and overridden practice policies to source contract 1.1.0 through the normal administration API before resuming them. Adopt the updated bundled catalogue through its existing adoption flow. Historical policies are not silently reinterpreted.

- A **Feedback** button in the header is now the one place to reach the Hephaestus team: **Share an idea**, **Report a bug** or **Send feedback**, with a dialog that asks for what that kind needs, and a link to the public issue tracker for those who prefer the open. Surveys wait in the same menu with their length; each new one is announced once and never opens by itself. A survey asks one question at a time, marks optional questions, takes **Something else** where its author allows it, keeps your draft when you close it, and lets you undo an accidental decline. Page and browser details go with a report only when you tick the box — ticked by default for a bug.

  Instance administrators can publish a survey for research as well as for product improvement. A **product** survey is read by the Hephaestus team and is never research. Where the instance names a research organisation, a **research** survey is offered only to members who currently take part in that study, is labelled as research with a link to leave the study, and its answers are that study's data. Results pages show invited, responded and declined counts, a summary per question with averages and a Net Promoter Score, every response, and a CSV export. The inbox badges ideas, bugs and feedback and lets you resolve or reopen them.

- Practice reviews assess each evidenced behavior in context, distinguishing useful actions, harmful actions, missing needed behavior and bounded avoidance. Developer practice pages retain both kinds of positive observation, and review guidance ties verification instructions to the change they actually exercise.

  Review history retains individual observations without inferred resolved or regressed statuses. Automatic cross-review progress footers are removed: a shared location or a missing observation does not establish that the same concern changed.

  Reactions and delivery receipts apply to the exact observation they reference. Different behaviors at the same location remain independent, so addressing or delivering one does not silently suppress another.

  **Operators:** Upgrade the server and review runtime together after draining in-flight reviews and feedback dispatches. Adopt the updated bundled practice definitions, review customized criteria for contextual behavior assessment, and remove `PRACTICE_REVIEW_PROGRESS_FOOTER` or `hephaestus.practice-review.progress-footer` from deployment overrides.

- Comments Hephaestus posts on pull requests, merge requests and issues no longer ask for reactions or
  replies it never read. They end with a link to answer or dispute the feedback in Hephaestus, which opens
  your own reviews of that work. A dispute now holds: a later review of the same work does not raise the same
  point about the same place again until you withdraw the dispute, and the setting that turned this off by
  default is gone. Workspace admins see each dispute, with your explanation, on its observation under
  Practice reviews, can filter for disputed observations, and can mark the observation incorrect or withdraw
  the feedback. The dispute forms say that admins read your explanation.
- Hephaestus can now send email. Set `SPRING_MAIL_HOST` (plus `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`,
  `SPRING_MAIL_PASSWORD` for an authenticated relay) and `HEPHAESTUS_EMAIL_FROM` on the application
  server to turn it on; leave the host unset and nothing changes. Authenticated SMTP requires TLS. Instance admins verify the relay with
  **Instance settings → Email → Send test email**, which reports relay acceptance, configuration problems, or why a test was withheld.
  People whose account has a verified email address receive a confirmation when they delete their
  account, naming its scheduled deletion deadline. These confirmations are queued in the same transaction
  as the account change and retried until that deadline when the relay is unavailable. Permanent SMTP
  send rejections are not retried. SMTP can deliver
  duplicates after a failed acknowledgement; relay acceptance does not guarantee inbox delivery.
  Silent Mode withholds email through the shared outbound guard. The local development stack gains a Mailpit inbox at
  `http://localhost:8025` by default (configurable with `MAILPIT_UI_PORT`). When you choose to activate email, the relay operator becomes a recipient of
  personal data; complete the processor checklist before setting the host. No relay configuration is required to upgrade.

  Optional email subscriptions start off and belong to each account. Administrators can opt in to an email for each new
  product-feedback submission; people can choose product and research survey invitations
  separately. Every optional email offers unsubscribe without sign-in. Survey invitations require an
  explicit administrator action, respect current eligibility and keep relay acceptance separate from
  in-app participation counts. Administrators may request one reminder after 72 hours and subscribe to
  end-of-survey summaries without receiving individual answers. Workspace administrators can opt in to
  Slack credential-revocation and GitHub suspension alerts, with recovery notices. Account linking,
  unlinking and administrator-access changes also send
  security notices to the affected account's verified address. Shared SMTP attempt budgets reserve
  capacity for essential mail; configure them to fit your relay before inviting a large audience.

  Turning a subscription back on does not restart optional email requested before the new opt-in.
  You can turn subscriptions off, including after losing administrator access or a verified
  contact, and while the instance's relay is unconfigured. Survey pauses and schedule edits remain
  consistent with concurrent invitation requests and summary scheduling. Retry batches share turns
  across failed notifications instead of repeatedly retrying only the oldest batch.

  Workspace connection alerts name the affected workspace and link to its current settings. Incomplete
  notification-preference updates are rejected instead of clearing choices, and the API documents the
  required version precondition. Slow preference saves show a saving indicator while choices remain
  unchanged until the server confirms them.

  Webhook receivers now wait briefly for monitoring to stop during shutdown and no longer report
  intentional cancellation as a broker outage.

  Self-hosted instances can run without email: personal settings hide unused email choices rather
  than showing setup warnings, while existing subscriptions remain available to turn off. Instance
  administrators retain setup guidance; survey invitations cannot be queued until sending is configured.
  Surveys and product feedback continue to work in the application without SMTP.

  Research participation now has one control in User settings, also linked from Slack. Account exports
  report that consent decision rather than an unrelated historical preference.

  **Operators:** custom clients must use the dedicated research-consent endpoint instead of the removed
  `participateInResearch` field on `/user/settings`. The shipped webapp already uses the consent endpoint;
  no SMTP setup is required to upgrade. See the migration note for custom-client details.

- Operators can set up encrypted off-host PostgreSQL backups with WAL archiving. The self-host stack now includes pgBackRest backup and restore overlays and example systemd timers. Configure a dedicated S3 bucket, keep an off-host copy of the encryption passphrase, use a separate read-only key for restores, and test backup failure alerts before unattended delivery.
- Each practice group in a review now gets independent limits for model calls and output tokens per practice. Operators can set them with `PRACTICE_REVIEW_PRACTICE_MODEL_CALLS` (default 12) and `PRACTICE_REVIEW_PRACTICE_OUTPUT_TOKENS` (default 16000). The model binding's timeout remains the whole-review safety ceiling, so later practices may not be reached when an earlier group takes a long time. A group that shows no sign of life for five minutes stops instead of waiting for that ceiling. When a long review fills the model's context, the next practice group gets the captured work again.
- Feedback on your Practice profile resolves by itself once three pieces of your reviewed work in a
  row come back clean on that practice, and the card names them. You can also mark a card addressed
  or not applicable yourself, and press the same answer again to reopen it. A newer card about a
  practice replaces the one still open about it, read or not. If your workspace changes how a practice
  reviews work, its open card closes and says why. A closed card leaves the page 30 days after it
  closed.
- Practice reviews now report whether a practice was met, not met, not applicable, or undetermined. Practice authors define the review occasion and evidence directly, without a nested occasion list. Automatic review conditions use each work type’s recorded state, rather than a shared draft flag. Changing when a practice is reviewed does not invalidate assessments of its unchanged standard.

  A met or not-met result recorded under an earlier assessment scheme, or with no scheme recorded, judged a single behavior rather than the whole practice: your review history still lists it as recorded, but a review's summary counts it as undetermined. A catalog update for a practice whose adopted version cannot be proved no longer preselects the offered version: choose current or offered for each changed field. A workspace copy made by an earlier release can compare updates against a recorded version matched by its saved source fingerprint; because that version may not show the original guidance or delivery, you also choose each changed field there.

  **Operators:** This pre-1.0 release removes the previous practice and observation API fields. Back up the database before upgrading, stop running reviews, and deploy the server, review runtime, webapp, and browser extension together. If observations serve a research or audit purpose, export the original observation fields first. The upgrade stops without changing anything if a stored practice definition carries a field the new contract does not read. Keep automated reviews paused until every active practice's criteria describe its positive standard. Update custom catalogue files and API clients to the new contract. Read the migration guide before upgrading; restoring the verified backup is the recovery path.

- Practice reviews now refuse bot authors and bot reviewers with a clear reason. Workspace admins can mark generated paths for each GitHub or GitLab repository in Review settings. Reviews keep that content as generated output, not hand-written work, and show the patterns and changed paths used for the review.
- Connecting a GitHub App installation to a workspace now confirms, through GitHub, that the person who installed the app owns the account it is installed on, and an installation can be connected to only one workspace at a time. If another workspace already holds it, the refusal names that workspace to its administrators. People who install the app from GitHub or from the workspace wizard land on the Hephaestus home page, and their workspace appears as before. **Operators:** turn on **Request user authorization (OAuth) during installation** on the GitHub App, set its callback URL to `https://<your host>/oauth/callback/github`, and set `GH_APP_CLIENT_ID` and `GH_APP_CLIENT_SECRET` to the App's client credentials.
- Each GitLab workspace now gets its own group webhook, which delivers only for that workspace. Events from nested subgroups, from projects created in or moved into the group, and group membership changes are picked up without waiting for the next sync, and a workspace connected to a subgroup no longer depends on how another workspace's group is named. What such a webhook reports is checked with GitLab before it is stored: projects, subgroups, user profiles and memberships are recorded as GitLab reports them to the workspace's own connection, so a webhook cannot rename, move or delete another workspace's project or subgroup, change a user's profile, or grant or remove access that GitLab does not show. A project moved out of the group, deleted, or no longer visible to the connection stops being monitored by that workspace, and a deleted subgroup's team is removed by the next scheduled sync. The group webhook registered by earlier versions is left in place and keeps working as before; delete it on GitLab once the new one shows up.

  **Operators:** set `WEBHOOK_ROUTING_SECRET` on the application server and the webhook receiver before upgrading; see the migration guide.

- GitLab reconciliation now removes comments deleted on GitLab, including merge request diff notes, only after a complete note listing for each issue or merge request. Incomplete listings keep the mirror unchanged.

  GitLab tokens are checked daily and rotated before expiry when permitted. Workspace owners and administrators who enable Workspace alerts receive an email when a token needs replacement and when it recovers. Refused tokens show a degraded connection with replacement guidance, and the connection page shows the observed token expiry without exposing the token. Use a dedicated token: rotation immediately revokes the old token.

- Heph starts getting ready as soon as you open it, in the webapp or in the Hephaestus app in Slack, so your first message no longer waits for Heph to start up. Heph now stays ready for 15 minutes after your last message instead of 5. Going back to an earlier conversation while Heph is ready no longer makes it forget what was said there. Operators can see how long developers wait for the first words of a reply, split into turns that found Heph ready and turns that had to wait, in the new `mentor_turn_first_token_seconds` metric; a custom proxy setup that pins Heph traffic to one replica should keep its affinity for as long as `hephaestus.mentor.idle-ttl-seconds`, now 900 seconds by default.
- Heph no longer has a workspace switch: it is offered to every member of a workspace where a Heph model is ready under **AI models**, on the web and in Slack direct messages, and each member's AI choice still decides whether it answers them. Workspace admins turn Heph off or on by turning its model rows off or on there. The floating Heph panel appears only where a Heph model is ready, and workspace settings now show where each capability is decided.

  **Operators:** the **Chat with Heph** switch is removed. Before upgrading, turn it off in any workspace that should not offer Heph; the upgrade carries that over by turning off the Heph model rows of every workspace where it is off, so no workspace gains Heph. The restore-clone lockdown now turns off every Heph model row; after lifting it, turn them back on under **AI models**.

- A member who finishes workspace setup can now open Heph as soon as a workspace admin turns on **Chat
  with Heph**. Before, the web app also needed a hidden per-account grant that only a database edit
  could add, so members were turned away from Heph. Heph now works the same way on the web
  and in Slack direct messages: it is available to every member of a workspace that has it on, and
  each member's AI choice still decides whether it answers. Turning Heph off or on takes effect
  without signing in again. A link to Heph in a workspace that has it off now says so instead of
  silently returning to the workspace home. When Heph can't answer a member, it now gives the actual
  reason on the web and in Slack alike: they chose No AI, they still have to make a required AI
  choice, or no Heph model in the workspace is within their choice. Before, every one of these was
  reported as Heph not being set up for their AI choice. In Slack, Heph no longer starts a
  conversation or shows that it is reviewing their feedback before it declines. Instance admins can
  still administer a workspace they are not a member of, but no longer get Heph there.

  **Operators:** Hephaestus no longer reads per-account `mentor_access` grants. If you used them to
  open Heph to only some members of a workspace, every member of that workspace can now use it. Before
  upgrading, turn off **Chat with Heph** in any workspace you are not ready to open to all members.

- **Operators:** the limit on one message from a Heph sandbox is now set with `hephaestus.mentor.max-frame-bytes` and counts UTF-8 bytes. If you set `hephaestus.mentor.max-frame-chars`, rename it before upgrading, as the migration guide describes.
- Heph conversations now run their sandboxes on connected workers. Web chat and Slack keep their admission, context and thread history on the application server. When all workers are full, Heph reports that it is busy and you can retry. A worker drain ends its conversations; your next message restores the saved thread on an available worker.

  **Operators:** You must run at least one connected worker for Heph and upgrade the server and workers together. Set its `HEPHAESTUS_HUB_URL` and `HEPHAESTUS_WORKER_REGISTRATION_TOKEN`. Heph has no in-process sandbox fallback. The application server can run with `hephaestus.runtime.worker.enabled=false` without a Docker client.

- Sandbox cleanup no longer removes a conversation's sandbox while the application container that started it is still running, however long the sandbox takes to start. Previously a reply from Heph that had to start a fresh sandbox could fail when cleanup, on any application container sharing the Docker host, ran before the sandbox's container existed. Each conversation sandbox now records the application container that started it, and automatic cleanup removes its network, storage and containers only once that container has stopped or restarted. Cleanup also no longer disconnects the model proxy from a network a sandbox is attached to.

  **Operators:** cleanup now keeps mentor sandbox networks whose owner it cannot establish, including those from before this upgrade, for you to remove by hand; a leftover from an application that cannot identify its own container blocks its conversation until you do. See the migration guide. Practice review sandboxes are cleaned up as before.

- Instance administrators can use **View as user** to open the normal workspace app as a member, including one who has never signed in: their profile, activity, practice pages, feedback, and saved Heph conversations. The view is read-only. Each view needs a stated reason and a recent sign-in, and every read is recorded with that reason. It cannot change anything for the member, does not complete their setup, and does not count as them having seen their feedback. When the administrator's recent sign-in lapses during a view, the app asks them to confirm access and returns to the same page. Profile pages and league stats show the right developer when two members share a username on different providers. Every read about the viewed member counts against the user-view rate limit (120 per minute per administrator by default), and views are refused while the rate-limit store is unavailable.
- Instance administrators can now answer a person's access or erasure request under **Instance
  administration → Person data**, without database access. Find the person by account ID or by exact
  provider user IDs from GitHub, GitLab, Slack or Outline, including people who never signed in.
  Names, logins and email addresses are never used to match.

  The preview counts the person's rows in every store and lists feedback still posted on a provider, so
  you can remove it there first. **Download JSON export** returns one file with the person's
  observations, feedback and delivery state, Heph conversations, activity, memberships, profile,
  preferences and collected Slack messages. It holds no credentials and no other person's feedback or
  profile. Erasure uses exactly the previewed rows, records per-store counts and the acting
  administrator but no erased content, and can resume after a failure.

  After erasure, Hephaestus does not review, give feedback on, record activity for or chat with the
  erased identities again, even when provider sync mirrors their upstream records. Observations and
  feedback about other developers stay with them. Hidden Heph memory in the person's workspaces is
  reset; visible conversations stay. Git history is not rewritten: the export lists repositories whose
  history may contain the person's commits, and the repository owner removes authorship at the source.

  **Operators:** Heph's hidden conversation memory resets once on upgrade. Visible messages, titles and
  times stay. Users may need to repeat earlier context to Heph.

- Workspace administrators can now review catalog updates field by field and accept or decline each practice without changing other workspaces. Accepting creates a new practice revision; declining leaves the definition in use and does not offer the same version again. Instance administrators can make the same field-by-field choice for customized bundled practices. Feedback delivery choices now live in each practice definition, so custom practices can use them and updates show when they change.

  Older adoptions record whether their comparison base came from a matching bundled practice or their current definition. Review an approximate base with care: content that was never saved cannot be recovered exactly.

- A new Practice profile page shows you how your recent work stands across practice groups, what held
  and what changed, and the feedback written from it. At the top, Heph sums up what happened since the
  review before the latest one, from your own reviews: the practices you keep holding, each with a
  line on what you keep doing; every standing, trend, group or feedback that moved; and the pull
  requests, issues, conversations and documents the reviews looked at. With fewer than two reviews so
  far, it covers the last 90 days. **What needs your attention** lists at most two practices you can
  act on today, and each row links straight to the card that says what to do about it.

  The feedback cards are split into newest, open, resolved and all. Every practice group is a row in a
  table ordered by standing, which you can reverse. Opening a group shows what it is about, its next
  step and its practices; the reviews and observations behind a practice open one level deeper when
  you select it, and you can respond to each observation there. A path above each panel's title names
  where you are, and each step in it takes you back there. Each observation carries the next step the
  review wrote for it even when nothing was posted on the work itself, and an observation that found
  nothing, had nothing to judge or could not decide shows where the review looked and why it stopped
  there.

- Practice reviews can read permitted work across connected repositories, Slack channels, Outline collections and developer history from one frozen workspace folder. Reviews no longer lose context to record-count caps or history windows. Access refusals are explicit, a workspace folder above 512 MiB stops before launch, and every accepted quote is checked against the files the review read. The folder is removed after admission or after an unsuccessful attempt's retention period, and a worker restart removes the folders of finished or unknown attempts.

  **Operators:** Upgrade the server and review runtime together. Apply updated bundled practice definitions, and move customized automated-review policies to source contract `1.3.0` through practice authoring. Historical approvals and observations keep their original contract; old policies do not silently gain the wider capture scope.

- The lists behind the Practice reviews overview are its tabs: **Reviews**, now at `…/practices/reviews/runs`, **Observations**, and **Feedback**, which was **Delivery**. **Reviews** can be filtered by more than one status at once and by **Result processing**. **Observations** can be filtered by **Outcome** and **Origin**, and the filter that was **Result** is now **Behaviour**. **Feedback** can be filtered by **Practice** and listed oldest first.
- Reviews, observations, feedback, reviewed work and practices open as panels over the Practice reviews page you are on, and links in a panel open the next record over it, so you keep your place; the page's address names the open panels, so you can share it. Feedback counts on reviews and observations now include every delivery state, so feedback that waits for approval no longer reads as "No feedback composed". These addresses no longer open, and nothing redirects from them; open the record from its list instead. Under `/w/<workspace>/admin/practices/`: `reviews/<review>`, `reviews/delivery`, `reviews/delivery/<feedback>`, `reviews/findings`, `reviews/findings/<observation>`, `reviews/observations/<observation>`, `reviews/targets/<kind>/<work>`, `runs`, `settings`, `autonomy`, `backfill`, `new`, `available`, `available/<practice>` and `<practice>`. For instance admins: `/admin/catalog/practices/new`, `/admin/catalog/practices/<practice>`, `/admin/catalog/groups/new` and `/admin/catalog/groups/<group>`.
- Practice reviews opens on an overview. Feedback that waits for your approval comes first, oldest first. **Review N pieces of feedback** opens the oldest; the arrows beside its place in the queue, such as **2 of 7**, step through the rest, and approving or rejecting one moves on to the next without leaving the panel, closing it once nothing else waits. Feedback opened from a list, a review or an observation opens on its own. One line below counts the reviews that failed or timed out, the reviews whose results could not be processed or delivered, and the feedback that failed to deliver. Then you see what the reviews did over the last 7 days, 30 days, 90 days or 12 months, stage by stage and against the period before, and how each practice turned out. Feedback is counted as awaiting approval, prepared, delivered, unconfirmed, withheld and failed to deliver, and each count opens the list of exactly the rows it counts. The upgrade adds an index on observations, which speeds up the overview and the date filter on the Observations list.
- The bundled catalog covers more of the work a developer does. Three practices follow a change from
  the issue to the merge: whether the change names the issue it implements, whether the merge leaves
  that issue's stated outcome confirmed, and whether a review ask the author deferred was turned into
  tracked work or explicitly waived. A new group, Building iOS apps well, reviews SwiftUI code — I/O kept
  out of views, state owned where it belongs, an interface a screen reader can use, structured
  concurrency, a preview with each new view, permissions declared truthfully, and colors that hold in
  both appearances — and runs only on changes that touch Swift files. "Log through the platform logger,
  not print" joins the code-craftsmanship group for every language the review reads. The tracking group is now named "Tracking work from issue to merge", and "Point the issue at its context" sits with the other issue-writing practices in "Writing issues a maintainer can act on".

  Two more lifecycle practices follow the work to its landing: "Merge only after someone else approved"
  judges the merge against the approvals that stood at that moment and is reviewed when the person who
  merged is the author the review is about, and "Plan the work in an issue before starting it" reads the
  linked issue's opening against the change's first commit. "Classify the issue the way the project
  classifies issues" now judges an issue against the labelling convention the project actually keeps
  instead of waiting for the issue to ask to be routed. A lapse the same developer has already heard about
  on three or more recent pieces of work is named in one line on the work and explained on the practice
  page, and two security practices run only on changes that touch a security surface.

  **Operators:** the pull request record a review reads now carries `merged_by`, linked issues carry their
  opening and closing time, and the project inventory carries the label scheme; no configuration changes.

- Operators can scrape Prometheus metrics without a user token from every runtime role on management port 9090. The supported Compose stacks keep this port on the private container network, without a host publish or proxy route. The public application port refuses the metrics endpoint. The observability guide now includes scrape configuration and alert rules for integration poison events, stale stream polls, LLM budget limits and failed agent jobs.

  Liveness and readiness remain available on the application port at `/livez` and `/readyz`. The supported Compose stacks update their health checks automatically.

  **Operators:** If you use a custom deployment, before upgrading, restrict port 9090 to trusted private services. Outside Compose, management binds to loopback (`127.0.0.1`) by default. For a remote scraper, set `MANAGEMENT_SERVER_ADDRESS` to a trusted private interface and restrict ingress with firewall policy. Update custom management probes to port 9090 (or a `MANAGEMENT_PORT` distinct from both the application and sandbox gateway ports). Update application-port health checks from `/actuator/health/liveness` and `/actuator/health/readiness` to `/livez` and `/readyz`. Do not publish or proxy the management port to the internet.

- Instance administrators see which release, commit and image digest the server reports from its verified release lock, and whether a newer release is published. To learn that, the server asks `api.github.com` once a day, unauthenticated and without any instance data; set `HEPHAESTUS_RELEASE_CHECK_ENABLED=false` on an air-gapped host to switch it off. The overview keeps a newer release apart from a failed, rate-limited, disabled or never-completed check, says whether the newer release carries schema migrations, and links its notes and the upgrade guide. Every runtime role reports the same identity under `release` in `/actuator/info`.
- Signing in or linking an identity now associates the account with its existing synced user; existing matching links are backfilled during the upgrade.

  **Operators:** Read-only user views replace impersonation. Remove clients of the impersonation endpoints and the write-override header, drop the impersonation lifetime setting, and replace the impersonation rate-limit settings with `HEPHAESTUS_AUTH_RATE_LIMIT_USER_VIEW_CAPACITY` and `HEPHAESTUS_AUTH_RATE_LIMIT_USER_VIEW_PERIOD`. Administrators who were inside an impersonation session sign in again.

- Slack conversation and Outline document practice reviews follow the workspace's people selection without requiring review of every monitored repository.

  **Operators:** A selected repository list, including an empty list, now limits repository work only. If you used it to stop all reviews, turn **Start practice reviews** off before upgrading. Existing channel and document collection permissions, people selections and AI choices still apply.

- Setup and User settings now ask one clearer research question: may the instance's research organization use your data for research on how developers work and learn, and how AI systems can review and support that work? That includes building and running benchmarks and evaluation datasets for such AI systems. The page says what data is used, who sees it, and what withdrawal can and cannot undo, and **What this means** gives the details. The terms and every answer are reworded. **Continue** is now **Save and continue**, and the settings switch is **Allow research use of my data**.

  **Everyone is asked once more.** After the upgrade, each account sees setup again, once. An earlier "yes" is not carried over to the wider question, so research use and research survey invitations stay off until the account answers.

  **Operators:** if you set `HEPHAESTUS_RESEARCH_ORGANIZATION`, read the operator obligations in the Legal Pages guide before you upgrade. If you cannot meet them, unset the variable first. See the migration note.

- Workspace administrators can see which monitored GitHub or GitLab repository or Slack channel failed to sync. Recent sync and historical backfill errors stay visible independently until their own sync paths recover.
- **Review this now** is on Activity: in a workspace that reviews practices, each of your own open pull or merge requests and each issue assigned to you can be reviewed on the spot, and if no review starts, a message says why. The **Review activity** page is gone from the sidebar. The reviews of your own work are under **Reviews of your work**, opened from the chip beside the title of your Practice profile, and you now read a review's details only where it recorded something about your work. Workspace admins find every piece of work Hephaestus recorded, reviewed or not, on the new **Work** tab under **Administration → Practices → Practice reviews**: opening one shows its observations and feedback, what was noticed and whether a review started, with the reason when none did, what every practice made of it, and **Review this now**.
- Practice reviews spend fewer model calls. A review turn now ends as soon as each of its practices has a recorded result. The reviewing model can also batch its searches and reads into one step. The leads the practice scripts find now appear with the practice they belong to, and no longer drop out of large reviews. File searches outside the checked-out repository work again. The agent image now runs on Debian 13 with Pi 1.0.
- Your Practice profile now lists the reviews of your work. Choose the chip beside the title,
  **Latest review** or **Review running**, to see each review that recorded something about your work,
  newest first. Each review shows the practices it found to improve, how many practices it reached and the
  feedback it left you, linked to its comment on your work in GitHub or GitLab. Narrow the list by kind of
  work or timeframe, ask for another review with **Review this now** where you may, and open a review to
  see what each practice saw in your work and everything recorded about it. Dates from an earlier year
  show the year.

  Review lists, here and in workspace administration, name a pull request or issue by its current title.

- The application server no longer holds the Docker socket. AI sandboxes, for practice reviews and Heph alike, run only on the worker container, and a sandbox without internet access can reach that worker's sandbox gateway and nothing else: not the application server, the database, the message broker or the internet. Each release now checks this on the supported install before it is published.

  **Operators:** The single-host install now runs the `application-worker` container as well. Run `./setup.sh` again before upgrading: it adds the worker registration token to `.env` and leaves your other values alone. The application server no longer joins the Docker group; only the worker needs `DOCKER_GROUP_ID`. Plan memory for three Java containers rather than two (5 GB, 3 GB and 2 GB by default), and set `SANDBOX_MAX_CONCURRENT` for the worker if you had raised it. `SANDBOX_DOCKER_APP_SERVER_CONTAINER_ID` is gone: each worker joins its sandboxes' networks as itself, so remove it from `.env`.

- Instance administration → Overview now shows configuration readiness. Settings that need action come first, each with a link to its section of the configuration guide. Optional settings you have not set are listed as optional, not as problems, and no setting's value is ever shown. The install guide points to this view after first boot and ends with your first practice review, whose feedback waits for your approval.
- The sidebar counts the feedback waiting for your approval beside **Practice reviews**, and beside **Practices** while that section is folded, so a decision you owe is seen from anywhere in the workspace. Under **Practices**, **Practice reviews** is now first and **Review** is now **Review settings**.
- Instance settings and connection lifecycle history now record the acting administrator by stable account reference instead of a display login.

  **Operators:** The upgrade drops the old administrator login attribution for silent-mode and instance model settings. It retains the settings and their change times. Old logins are not matched to accounts. It also clears `actor_ref` and free-text `detail` from existing `ADMIN` and `USER` connection audit rows. Event types, state changes and times remain. New connection history uses typed account references; provider and system event references remain. Take a verified backup before upgrading if you need the historical attribution for your retention policy.

  Membership-history subject references that have no exact contributor ID are also cleared. Role
  changes and their times are kept. Person erasure preserves another administrator's attribution on
  shared history rows and removes only the erased person's actor or impersonator reference.

  Pending integration authorizations must be started again after the upgrade. Older signed OAuth states are rejected rather than interpreting their historical display-login attribution as an account reference.

  New pending integration authorizations are tied to the initiating account and removed by person erasure. Existing nonce rows remain without account attribution; no old identity is inferred. Erasure revokes sign-in sessions as soon as the job starts, including when a later store step needs a retry.

  Restored clones still engage Silent Mode before boot. The offline restore lock leaves the account
  reference empty; it does not invent an administrator from an operator label. The lock reason and
  change time stay.

- **Needs you** on Activity shows GitHub review requests to a team you are in under **Waiting on others → Requested from your team**, each naming the team it asks ("via payments"), without counting them as yours. When a GitLab author asks for your review again after you approved or requested changes, the merge request is under **Review requested**. A review request is covered only by another reviewer's approval or request for changes; your own earlier review never covers it.
- Webhook monitoring no longer reports false losses for filtered consumers on shared streams. It now
  reports each stream's current pending and unacknowledged work instead.

  **Operators:** replace alerts on the removed `webhook.stream.unacknowledged.deletions` and
  `webhook.stream.unacknowledged.gap` metrics with sustained backlog alerts. See the webhook ingestion
  operations guide for the new metrics and their limits.

- Workspace admins can withdraw a card from a developer's Practice profile when what it says is wrong but the
  observations behind it are right, and restore it later. Each action needs a reason and stays listed on the
  feedback's page. A withdrawn card the developer had not seen never appears; one they had seen becomes a short
  notice that it was withdrawn, and what it said is left out of the feedback given to later reviews and Heph.
  The observations are unchanged, notes posted on the work are not changed, and nothing is sent again on
  restore.
- Choose once whether your work may use in-house AI, approved cloud AI, or no AI for practice reviews and Heph. Your answer applies across your workspaces and can change in User settings. Workspace setup compares what each answer permits and shows which models are ready there. Where declared, it shows the model maker and the service that receives requests, including Logos, separately from who operates the model. Workspace owners can ask members to choose on their first visit and can set required account links separately.

### Patch Changes

- A feedback card that closed because your workspace changed its practice no longer counts clean work
  toward a resolution it cannot reach. The tab that lists finished cards is now **Resolved and closed**,
  since it holds closed cards as well as resolved ones.
- A practice review now reads a pull request's or merge request's closing link as a candidate that may
  close the issue on an eligible merge, and whether the issue is closed only from its recorded state.
  Before, the evidence a review read could describe an open issue as already closed by an open merge
  request. A merge request stored as closed by its merge now counts as merged when a review checks that
  the linked issue's outcome was confirmed.
- Practice reviews no longer treat issue numbers inside HTML comments in a pull request or merge
  request description as linked work items. This excludes commented template examples.
- Saving a customized practice group in the instance practice catalog, or keeping a customization after a Hephaestus update changed that group, no longer fails. Groups customized under an earlier release keep their saved history.
- Disconnecting a GitHub, GitLab, Slack, or Outline connection no longer marks it disconnected when erasing its mirrored data fails. The connection stays connected with its credentials, so the disconnect can be retried until the data is gone, and nothing is removed at the provider until the disconnect has completed. A provider that cannot be reached still does not block the disconnect. Disconnecting a connection whose integration is disabled on the instance is now refused instead of leaving its data behind.
- A practice review no longer ends without observations when the model cites a pull request record as if it were a changed line, and no longer loses a practice group when the model cites the change by the line numbers of its diff view instead of the changed file. When the model quotes a binary file, the review now points it to the commit that adds the file, which it can cite, and no longer to a file list that is then refused as well.
- A new AI provider connection now uses the Responses API unless you clear the checkbox. For models
  and providers that support it, this API can preserve reasoning between tool calls. Support depends on
  the provider, model, and deployment. Existing connections keep their API; to change it, create a
  Responses API connection and recreate the model entries and bindings on that connection.
- Hephaestus now describes a practice as a way of working everywhere it speaks about one: the practice
  editor, the Slack home tab, feedback on practice pages and the review guidance it writes from. The
  wording of the review criteria of 29 bundled practices changed to match, so workspaces that adopted
  them are offered an update in their practice catalog; accepting it is optional.
- A GitLab issue's latest review now stays current when the next scheduled sync finds nothing new. Previously, a review of an issue that was created, edited or closed in GitLab could disappear from the developer's practice standing a few minutes later, without anyone touching the issue. Real edits to the issue's text, state, type, milestone, labels or assignees still retire the review as before.
- The bundled "Plan the work in an issue before starting it" practice now reviews a partial merge request
  or pull request that explicitly names its issue with `Related to #N`. It compares the issue's opening
  time with the first commit without claiming that the partial change closes the issue. Unresolved or
  excluded references leave the outcome undetermined or not applicable, and oversized linked-issue
  captures are withheld rather than silently truncated. Workspaces that already adopted the practice
  keep their version until an administrator accepts the offered update.
- When you answer feedback on an open pull or merge request, by editing its title or description or by pushing a fix, Hephaestus now reviews the practices that feedback was about again once your changes settle. The new result replaces the earlier one on your practice page and in conversation with Heph. Previously only a Draft/Ready toggle or a manual review request did this. Several edits and pushes in quick succession still lead to one review, only practices whose latest result on that work was a problem are reviewed again, and a label or assignee change does not start one. Practice authors can also choose "Title or description edited" as an occasion for a practice.
- A practice review now finishes when a practice does not apply to the work or the evidence cannot settle it, instead of failing after its observations were recorded.
- Practice reviews cancel context compaction when its turn expires and wait for the session to stop
  before starting another turn. A slow compaction no longer causes later turns to be refused as busy.
- A practice review reads the record as it was made. A GitLab approval now carries the moment the
  reviewer gave it, read from the approval's own note, where it used to carry the merge time and so
  looked given at the merge. The description's own words are told apart from the merge request
  template the project ships, so a template's example issue, checklist or heading is no longer read
  as something the author wrote. Whether the work was planned in an issue first, what became of each
  review ask, and which linked issues state an outcome are now laid out fact by fact before the
  review decides, and the practices that read them say which fact decides.
- A practice review now reads the whole review record. The commits of a change are staged as a record
  a review can quote — each with its message and the files it touched — so feedback about commit
  subjects and cohesion cites the commit, not the pull request title. Inline comments carry their
  thread, reply and side, threads carry their id and opening time, every submitted review decision is
  kept with its summary text, and the pull request record names its labels, assignees, milestone and
  whether it merged. A GitLab note on a removed line keeps its line. The practices that judge review
  engagement, unresolved threads at merge and merging after approval read the record as rows the
  review decides on, and a review is told which record files were not captured so it does not look
  for them. Hephaestus's own inline notes are no longer fed back to a review as a reviewer's comments.
- Practice reviews handle feedback submissions one item at a time, so one invalid item does not
  discard valid items in the same call. The review reserves context for composition and reports
  refused submissions with their reasons. Bounded recovery handles empty submissions and repeated
  commands without extending the review deadline. Delivery remains subject to approval and channel rules.
- Practice reviews handle drafts, pushes and merges consistently across GitHub and GitLab.

  - A GitLab merge request opened ready for review is reviewed once, not twice. Students no longer earn
    double activity points for opening it.
  - New commits pushed to a GitLab merge request are now reviewed, as they already were on GitHub. Pushes are
    grouped for review at the latest commit after ten quiet minutes or sixty minutes from the first
    push. Cooldown and capacity can delay execution. A push during cooldown waits instead of being dropped.
  - A draft is reviewed only for the practices set to review drafts.
  - Feedback from a review that ends after the work was merged now reaches the developer's practice page
    and conversations. The setting for merged work now controls only comments on the merged work itself.
  - A lapse that a later review of the same work found fixed no longer counts toward a developer's
    recurring lapses.

- Practice-review instructions now ask the review to check that a practice applies before judging the work against it. The instructions make clear that finding nothing wrong is not a reason to apply a practice. Summaries and rationales are asked to separate new behavior from existing behavior, and to claim test coverage only for the behavior a test exercises.
- A review on your practice profile now counts the practices it assessed itself apart from those an earlier review of the same code already answered, and from every practice it lists. A practice an earlier review answered links to that review. For workspace admins, its delivery note now says this review recorded no new observations, rather than that there were none.
- GitLab merge requests are reviewed when a separate worker runs practice reviews. If you run the
  worker outside the reference Compose files, give it the application server's `GITLAB_ENABLED` and
  `GITLAB_DEFAULT_SERVER_URL`.
- Practice reviews now accept evidence quotes copied exactly from annotated diffs. Line numbers,
  file paths and quoted content remain verified against the captured change.
  The review runtime preserves quoted whitespace and asks for a correction when indentation or
  punctuation differs, rather than accepting quotes that admission would later refuse.
  Quotes from metadata and other text artifacts are also checked at their cited lines before admission.
- "Say which acceptance criteria are done" now uses process review framing for the author's done and deferred statements. Catalogue adoption applies the updated criteria; existing workspace criteria and their history are preserved.
- Replace the web application's styling utility dependencies with shadcn's maintained class-merging library, preserving component style overrides without requiring upgrade steps.
- An issue edited soon after its last review is now reviewed once the workspace's review cooldown has passed. Previously, a fix made in answer to feedback inside that window was skipped for good, so the issue kept the old feedback until someone edited it again. Several edits made during the window still lead to one review of the issue as it stands when the window ends.
- An observation's summary on your practice page is now always the whole phrase the review wrote. A
  summary that ran too long used to be cut at a comma or colon, which could end it mid-quote; it is
  now sent back to be rewritten, and one that stays too long is not recorded.
- The Slack integration page no longer shows a connection as Connected, or promises that the weekly digest will post, when its stored bot token can't be read. It now says the token is unreadable and that you can fix it by restoring the original server key or reconnecting Slack. The test message stays unavailable until then, and your saved digest settings are kept.

  The Disconnect Slack confirmation explains what happens to data stored in Hephaestus and messages already sent in Slack, without claiming whether Slack will still show the app as installed.

- You can respond to feedback that was posted only as line comments on a pull request or merge request, even when there is no summary comment.
- Approved feedback is now posted to the pull request, merge request or issue when you approve it. Before, approved feedback was never posted: it was recorded as withheld because the approval looked stale. Feedback approved before this release stays withheld and cannot be approved again. To send feedback on that work, open it under **Administration → Practices → Practice reviews → Work**, use **Review this now**, and approve the new proposal.
- Approved feedback on a GitHub or GitLab issue is now posted on that issue. It used to stay prepared,
  approved and sending without ever appearing, because it was addressed as if the issue were a pull
  request. Feedback that fails before it is sent, because GitHub or GitLab was rate limited or could not
  find the pull request, merge request or issue, is now retried and marked failed if it still cannot be
  sent, instead of being held indefinitely.

  Upgrading requires no action. Feedback this fault left with an uncertain delivery outcome before the
  upgrade stays held; Hephaestus does not resend it automatically. A missing comment on the reviewed work
  does not prove the feedback was never delivered. Check the provider before any operator-approved recovery.

- **Merge only after someone else approved** no longer credits an approval from an automated account, such as a bot or service account, as another person's review: a merge whose only approvals came from automation now counts as merged without review. A bot's request for changes likewise no longer counts against a person's approval. Workspaces that adopted this practice can accept the change under **Review updates**; until a workspace administrator does, their reviews keep using the earlier criteria, and an instance catalog entry you customized keeps its own wording.
- Reviews no longer post, or queue for approval, generic praise for practices they wrote no note about; those practices still count on the developer's practice page. Automatically posted comments no longer open with the review's free-form introduction, and a comment about a problem is no longer held for approval because a practice that needs approval did not apply. Review records now list only the observations a posted comment was written from, and a line comment that failed to post is recorded as failed.
- Database upgrades now stop before baseline synchronization when an installation has not completed v0.77.4. The error names the required release and links the synchronization instructions. Release checks retain the v0.77.4 upgrade path and verify that v0.76.0 is refused.

  **Operators:** Before upgrading to 1.0, follow the upgrade-path table. Databases older than v0.77.4 must run v0.77.4 once before baseline synchronization; databases already synchronized on v0.78.0 or later upgrade directly.

- Bouncy Castle is updated to 2.73.12, which fixes a name-constraints bypass through a trailing dot
  (CVE-2026-8763) and a denial of service through lazy ASN.1 sequences (CVE-2026-13506).
- Updates the server's cryptography dependency to fix certificate name-constraint validation and nested ASN.1 parsing vulnerabilities. No operator action is required.
- Screen readers no longer announce GitHub, GitLab, Slack and Outline logos as extra images next to text that already names the provider.
- Three bundled reviewer practices now read inline review comments from the file that holds them, so a reviewer's inline reasoning or vague note is no longer missed. Two of them also read the text that a reviewer writes with an approval or a change request, as the third already did. A printed API or error response no longer counts as a credential leak unless it can carry a credential. The bundled criteria no longer quote text from real pull requests or issues: every example is invented.
- Remove an unused documentation dependency and simplify internal styling and mentor text handling without changing displayed content or requiring upgrade steps.
- You can adopt "Record the outcome of a closed issue" to review whether its body and discussion account for completed, dropped or deferred work. Later comments can correct the record. The existing before-close practice remains unavailable for automatic review.

  Queued closure reviews now stop before model calls when capture finds their submitted evidence has changed.

  Human issue comments remain review evidence when they quote a Hephaestus marker. Hephaestus’s delivered comments are excluded by their recorded provider identities, not their text.

- Practice reviews now follow changes to closed issues, including later outcome confirmations and repairs. Updates assess the current issue record without repeating its historical closure assessment.
- Practice-review instructions check that an observation's derived outcome agrees with its evidenced rationale. Appropriate omissions do not justify negative observations or automatic positive credit. Severity follows each practice's consequence-based criteria, and a missing changed test file does not establish that tests were not run.
- Feedback comments stay focused on the current pull request, merge request or issue. A problem is no longer cut down to a one-line reminder because earlier reviews found it on other work.
- When connecting Slack or Outline asks you to confirm a recent sign-in, the page now offers **Confirm access** with an account you have already linked and brings you back to where you started, such as the accounts step of onboarding or Settings, so you can connect again. Previously its sign-in link sent a signed-in developer straight to the workspace instead.
- Connecting a Slack workspace that another Hephaestus workspace already uses now says so in plain words instead of showing an error code, and names that workspace only to people who administer it.
- Reconnecting an integration now opens its sync history on the first page without briefly showing the previous connection's jobs.
- Study-enabled instances reject research organisation names that cannot fit in the consent record before users sign in. Upgrade checks now answer the research question with the organisation shown in the current notice.
- Bundled practices use consistent evidence and outcome boundaries. Reviews no longer skip security or dependency changes merely because familiar keywords are missing, treat missing capture as a judgment about your work, or use a pull request's creation time to claim that planning preceded development. Review-size guidance uses the actual review burden rather than a universal line or file limit.

  Issue classification remains available as guidance but needs human review: the captured issue metadata does not establish the project policy that requires particular labels, owners or milestones. Hephaestus no longer infers that policy from label frequency.

- Heph receives a bounded summary of your workspace's stored work and recorded review outcomes on each turn, including whether reviewed text and code still match the stored work. Unavailable evidence and provider freshness remain unknown.
- Practice summaries no longer count observations with an outdated or unknown review basis, and practice standing histories do not restore older claims when newer claims are hidden. The browser extension distinguishes an unknown review basis from a changed practice standard.
- Simplify internal styling dependencies without changing component appearance or requiring upgrade steps.
- Environment examples no longer list the unused PRACTICE_REVIEW_FOR_ALL setting. Configure practice
  reviews through workspace administration. AI price validation uses No metered API cost, matching
  the option in the model editor.
- The landing FAQ explains your AI choice, private Practice profile, and approval before feedback is
  sent on the work. Slack reminders count pieces of feedback.
- Hephaestus is easier to use with a keyboard or a screen reader. Every page has its own title, a screen reader announces the page you reach, and the sidebar is a navigation landmark. The skip link shows when it gets focus instead of hiding under the sidebar, dialogs open on their first field, and a panel you reach with Tab shows that it has focus. Heph's mark and the landing figure stop moving after a few seconds. A pressed button is visible in the dark theme, and two colours that were too faint there are readable. The header and filter toolbars no longer scroll sideways in Firefox at a narrow width, and the practice list no longer hides what a catalog label means in a tooltip: the explanation is on the practice itself.
- Workspaces connected to multiple integrations keep receiving events from each one when another integration's event subscription needs a retry. Stopping a workspace also accounts for every active subscription, including one that initially failed to stop.
- Bundled practices distinguish missing evidence from missing behavior and use context-specific expectations for test changes, review explanations, generated files, dependency updates and documented decisions. Shared review guidance no longer assumes a fixed set of available sources or treats an unavailable quotation as proof of absence. A new authoring guide explains how to define and evaluate custom practices.

  Existing workspace practices remain independent copies. Review and adopt revised criteria deliberately; these changes do not enable automatic feedback.

- Practice reviews preserve nonblank citation file identifiers exactly instead of stripping meaningful surrounding spaces. Progress replies describe recorded results without calling them exhaustive review, and context-budget reminders request supported claims without a per-practice observation quota.
- Private feedback preparation now rejects guidance attached to a practice that has no negative observation, so it can be corrected before delivery instead of disappearing from conversation. Feedback on the work can still reinforce a demonstrated strength.
- Practice feedback keeps actionable advice about deferred work. Your review details show the authored next step without substituting a whole provider comment when no next step is available.
- Practice feedback and Heph's replies use more direct writing guidance, preserving evidence and uncertainty while avoiding repetitive openings and assumptions about how a developer worked.
- Practice feedback and Heph are now told to describe what recurs in your work as a practice, a way of working or a repeated pattern, including when they refer to earlier feedback or earlier replies that used older wording.
- Your Practice profile no longer shows lapses your work does not contain for five practices:

  - **State how to verify the change** no longer treats the `Closes #12` example in a merge request
    template as the issue your change adopts. It accepts a sentence that says where to look and what
    is now there, a declared prerequisite such as your own API key, and a generate-and-build route for
    a project rename. It still flags a check that needs a secret nobody says how to provide.
  - **Keep each commit to one logical change** judges what each commit holds, not how its subject is
    punctuated. "Add cast fetching, and adjust movie fetching" is one change. A README commit that also
    renames the source tree or adds views is two.
  - **Validate inputs and edge cases at the boundary** stops flagging values Swift already makes
    optional, slashes inside strings, framework callbacks and guards that sit in another file. It still
    flags a slice such as `cast[0..<2]` behind only an `isEmpty` check.
  - **Avoid crashing on recoverable problems** judges only the crash operators you write, such as
    `!`, `try!` and `fatalError`. A `try!` or `fatalError` inside a preview, and data you ship with
    the app, are not lapses. An unchecked subscript is judged once, under the input practice.
  - **Respond to each review comment** no longer counts Hephaestus's own notes, praise, or advice a
    reviewer posted with their approval for a later iteration as open threads. It also accepts the
    reviewer's own "thank you for incorporating the changes" as a closed loop.

  Workspaces that adopted these practices receive the change as an offered practice update.

- Container image builds now apply available operating-system security updates even when the same commit is rebuilt, while retaining the cache for application dependencies.
- When an issue on GitHub is marked as blocked by another issue, or unmarked, Hephaestus now records the change as soon as the `issue_dependencies` webhook arrives. Before, it waited for the scheduled sync. A sub-issue or blocking issue in another repository is no longer stored in the wrong repository. Before, it could overwrite the issue with the same number there. The GitHub guide now lists every fine-grained token permission that Hephaestus uses, and what stays empty without each one.
- On GitHub, review requests to several people within the same second are all stored, so Heph and **Needs you** see every one; before, all but the first went missing until the pull request changed again.
- GitLab approvals no longer inherit a merge request's update time or a webhook's arrival time. For a merged merge request, Hephaestus recovers the approval dates GitLab reports; when an approval cannot be dated reliably, Hephaestus keeps its time unknown rather than claiming it happened before the merge, and keeps the approved commit unknown when GitLab does not say which one it was.
- GitLab bot and service accounts are now recognised as bots from what GitLab reports about them, whatever their username, so an approval by an automated account no longer counts as a person's review. An account already known to be a bot stays one when a later update does not say, and an account GitLab reports as a person is corrected to one.
- GitLab inline review discussions now keep their resolved or reopened state in practice reviews and in conversations with Heph, including discussions Hephaestus first saw through a comment webhook, and an older read of a merge request's discussions no longer overwrites a newer one. GitLab documents an event when all discussions on a merge request become resolved, and Hephaestus picks that up right away; other resolution changes appear the next time Hephaestus reads the merge request's discussions.
- A GitLab workspace on a subgroup now includes everyone GitLab lists with access to the group: people who reach it through a parent group or a group invited to it, tutors listed in a team subgroup, and students who are members of one project only. Their merge requests are reviewed when marked ready, and a merge request marked ready before the member sync picked up its author is reviewed once it has, instead of being passed over. People keep the highest role GitLab lists for them, and someone only a subgroup or a project lists is a member but not an administrator. Someone who loses access leaves the workspace at once when GitLab reports it, or otherwise at the next sync that GitLab answers in full; a pending e-mail invitation no longer stops that sync, and removing a direct membership someone also holds through a parent or invited group keeps them. The workspace owner is kept. A member hidden from workspace activity who loses access is hidden again if they return. A merge request opened under **Administration → Practices → Practice reviews → Work** now tells an author who is not a workspace member yet apart from a repository or base branch outside review coverage, and the review screen's **People** count no longer includes the owner's linked profile from another provider.
- Practice reviews of a merged GitLab merge request now know who merged it. Hephaestus keeps the merge commit GitLab reports and reads who merged the merge request, and when, from GitLab after the merge. A practice about merging, such as merging only after approval, is reviewed when you merged your own merge request; when someone else merged, it is not attributed to you. Until Hephaestus learns who merged, the review waits and shows "Who merged this is not known yet" instead of running without that practice. An approval given after a new push counts as an approval of the new commits rather than of the commits before the push.
- On GitLab, removing everyone assigned to an issue or merge request, or a merge request's last reviewer, now takes effect as soon as GitLab reports it; before, the old assignees and reviewers stayed until a later sync corrected them.
- A GitLab project that is renamed or moved inside the connected group keeps a single monitored repository, with its sync progress and practice review selection, even when work on the new path arrives before the rename itself or a sync finds the new path first. A workspace that already monitors a project twice is repaired the next time a sync or a project event reports that project, and the remaining entry keeps the review selection of both. Adding a GitLab project by hand no longer creates a second entry for an already synced project the workspace monitors under another path. Syncs and project events no longer add a monitored repository once the GitLab connection is disconnected, or for a project outside the connected GitLab instance and group. Adding a repository by hand to a workspace with no active GitHub or GitLab connection is refused with a request to connect one first.
- Heph and the activity pages no longer report GitLab approvals or requests for changes that nobody gave. A merge request in a project that requires no approvals is not called approved until someone approves it. A standing request for changes is shown even when the approval rules are met. A comment on a merge request no longer turns the commenter's approval into a request for changes. Approvals that still leave required approvals missing are now recorded as the reviewer's own approvals. On upgrade, approvals that were wrongly turned into requests for changes are withdrawn. Merge requests that were marked approved with no approval behind them show no decision until the next sync reads them again.
- GitLab webhooks you have given a signing token (GitLab 19.0 and later) are now verified by their
  signature. Before, the signature was not recognised and such a hook was accepted on its secret token
  alone. A delivery whose signature is blank, malformed or wrong is now rejected even when its secret
  token is correct, so `WEBHOOK_SECRET` must be that hook's `whsec_…` signing token. Hooks Hephaestus
  creates still use only a secret token and keep working unchanged.
- The GitLab workspace wizard now waits until it knows your server's GitLab instance and creates the
  workspace there, instead of briefly showing gitlab.com and validating your token against the wrong
  server. GitLab workspaces are created only on the instance Hephaestus syncs from
  (`GITLAB_DEFAULT_SERVER_URL`); any other instance is refused before your token is sent or stored.
  The new workspace belongs to your GitLab account on that instance, so link it first. When GitLab
  refuses your token or does not return your groups, the wizard says so instead of showing an empty
  list. A GitHub workspace you create now belongs to your GitHub account, even if you linked GitLab
  first.

  The workspace connections API (`POST /workspaces/{slug}/connections`) no longer adds GitLab
  connections; GitLab is connected by creating a GitLab workspace.

- The build no longer resolves a vulnerable FreeMarker while generating provider clients. It is used only to generate code at build time and never reached a running Hephaestus, so no deployment is affected.
- Chatting with Heph reads more easily: your newest message moves to the top so the reply reads down from it, and the view follows the reply only while you stay at the end. When Heph has to start up before its first reply, the chat now says so instead of only "Thinking…", and screen readers announce it.

  New chat in the floating panel starts a separate conversation and keeps your previous chat available in the sidebar.

- Heph's review-discussion guidance gives stored work precedence over its earlier explanations.
- Heph now finds the stored review detail of a developer's pull request or merge request, and the evidence of an observation, from the exact reference listed beside each item, instead of guessing a path from a number. When it asks for a path that does not exist, it is told where to find the right one.
- Heph keeps more of your recent discussion word for word when shortening long conversations.
- Heph reads a developer's review history as a short overview and looks up an observation's evidence only when a question needs it. It shortens a long conversation before answering, and says so with an error when it cannot, instead of sending the whole conversation again. When Heph has already shortened a conversation and its answer still runs out of time, asking again continues from the shortened conversation instead of starting over.
- Hephaestus now refreshes a GitLab merge request's readiness — its pipeline, merge status and approvals — after activity on it: opening, updating or pushing, and approving or withdrawing an approval. Newer pipeline and approval information is kept when an older notification or read arrives late, and a push that resets approvals no longer leaves the merge request reported as approved. The readiness Heph reads tells a commit GitLab reports without a pipeline apart from a skipped pipeline and from checks Hephaestus could not read.

  For GitHub and GitLab alike, what Heph reads for merge advice now also includes your merge request's description and the text of the issues the provider records it as closing, both shortened when long, so an open condition can inform the next step. A closing link does not mean the issue's conditions are met.

- Heph can now read the stored review discussion of a developer's closed or merged pull request or merge request — approvals, notes, inline threads and the issues it closes — and says whether that work was merged, when and by whom. What it reads is Hephaestus's stored copy, not a live check with GitHub or GitLab. Its merge readiness list still shows only open work.
- Heph now sees earlier review results beside the latest one for the same practice on the same pull request, merge
  request, or issue, so after you fix your work it can tell what the earlier review found from what the later one
  found. It also sees results where a practice did not apply or could not be decided, when they were measured under the
  practice's current review rules and may be used in conversation, so it can tell them apart from a review it cannot
  see. What Heph sees is a bounded recent sample, not your full history; your practice page shows your current standing.
- Heph now considers reviewer conditions and the latest recorded checks and merge status before suggesting
  that you merge a pull request or merge request. It includes conditions in general comments and inline
  threads, and tells you when its record is incomplete or may lag GitHub or GitLab.
- The thumbs up or thumbs down you give one of Heph's replies now stays selected when you reopen the conversation. Previously your choice was saved but appeared cleared after a reload.
- Heph's replies no longer lose words while they stream, and Heph only shows a reply as finished once it has been saved. A reply that cannot reach you intact, or cannot be saved, now ends with a clear error instead of passing as a finished answer, and when you reopen the conversation that reply is marked as interrupted and incomplete.
- Heph no longer answers that no note was proposed, rejected or delivered for your pull request or merge request
  just because it cannot see one. It sees only the records of your feedback it may use in conversation — not feedback
  waiting for a reviewer, a reviewer's decision, or feedback it may no longer use even if it reached you — so when it
  sees no note for a piece of work, it now says it cannot tell what happened there instead, and still tells you what
  reviews observed on that work. Changing your work no longer by itself removes delivered feedback from Heph's view;
  when the work or the practice has changed since the review the feedback is based on, Heph treats it as possibly out
  of date.
- Heph now sees which version of a pull request, merge request or issue each recorded review read, and whether your work still matches it, so it can tell you when a repair has not been reviewed yet. Marking feedback as addressed counts as your reply, not as a new review.
- Heph can check recent retained practice reviews on work you authored, including reviews that recorded no observations.
- Heph only shows feedback about an observation that is really about you and that it may still raise. Feedback naming an observation that does not exist, belongs to someone else, or may no longer be raised is no longer shown in the conversation, in the web app or in Slack.
- When Heph raises practice feedback in a conversation, the feedback now appears in its reply, in the app and in
  Slack, and is recorded as delivered only once that reply reached you. Conversation feedback recorded earlier
  without a record that it was shown is now marked unconfirmed rather than delivered, and is not raised again.
- Heph can now tell a practice that simply went well from a recorded delivery failure. For your most recent
  feedback, it sees what Hephaestus recorded as delivered to you and where — on your pull request or merge request, on
  your practice page, or in conversation — whether feedback prepared for your practice page has been opened, and when a
  delivery was recorded as failed.
- Heph now tells your own replies on a pull request or merge request from what others wrote, and an automated account's approval from a person's. It no longer takes an edit to your description for new commits, and it names something you did well only when it can point to it.
- Issue feedback now shows earlier observations as historical when the issue changes, even if a later review cannot finish. Edits also retain the person who made the change without treating that person as the developer under review.
- Practice reviews of issues, Slack conversations and documents read the reviewed item again. Since the workspace folder change they could stop with missing evidence even though the issue, thread or document was available.
- Updates the server's JSON library to fix a denial-of-service vulnerability, in which a request with an
  oversized duration or date value could hold a server thread for minutes. No operator action is required.
- Practice edits now keep the work a practice applies to and the person it judges. Changing either setting requires an explicit edit. Catalog previews show both settings before a practice is added. The new review fingerprint can mark older catalog copies as having an update available and older review results as stale after the next definition edit.

  Previously saved practices are not repaired automatically. Check practices edited before this fix if their gate or person judged may have changed without notice.

- **Confirm the linked issue's outcome** credits the issue as Hephaestus captured it: a checklist ticked or a closing sentence added after the merge counts. The review does not say whether that happened before or after the merge unless independently dated evidence shows it.
- When you edit the title or description of a closed issue that merged work linked, Hephaestus reviews the issue's outcome confirmation for that merged work again if the issue differs from what the earlier review read. Feedback from the earlier review that has not reached you yet is withheld only when the new review finds the practice met; earlier feedback stays in your history.
- Heph distinguishes the review results available in a conversation from the observations a completed review may have recorded.
- Heph uses the workspace's configured mentor timeout for each turn, including compaction, and stops an unresponsive runtime before another turn can reuse it.
- When a Heph reply stops early, the server and sandbox logs say why: the browser disconnected, the connection timed out or failed, or the reply was aborted. Each entry names the workspace and conversation and carries no conversation content.
- Heph can read the practice criteria used for a recorded observation when discussing its result. Criteria that cannot be loaded in full are marked unavailable.
- Heph, practice reviews and feedback speak of practices, and ask for a missing rationale instead of supplying one the work does not show.
- Heph is explicitly instructed to use the current practice vocabulary, including when discussing older feedback or conversation history.
- Heph offers a next step when it answers your question or there is work left to do.
- Heph reports a failed reply in web and Slack chats when the model cannot respond after its retries, so you can try again.
- Mentor usage and cost include reported calls before an automatic retry. If that turn's accounting is unavailable, its usage and cost remain unknown.
- When your workspace withholds a comment because the pull request or merge request has merged, eligible feedback for your practice page and conversations with Heph is prepared promptly.
- Practice criteria, rationale and examples can be updated with multiline Markdown without being rejected as blank. Whitespace-only updates remain invalid, and omitted fields remain unchanged.
- "Log through the platform logger, not print" now treats `NSLog`, the `os_log` functions and Android's `Log` calls as platform logging, whatever tag a `Log` call uses, rather than as print statements.
- Observation severity now appears for missing desirable behaviour as well as present undesirable behaviour, and never for positive outcomes.
- Workspace members can no longer read other developers' observations on a pull request through the
  API. Observations are shown only to the developer they are about, and to workspace admins in
  Practice reviews.
- The Outline collection picker stays open while adding collections, preventing a dismissed batch from interrupting a newly opened picker. It closes on success and can be dismissed again after a failure.
- Error messages in the web app, the browser extension, emails, and the notes that Hephaestus posts to Slack, GitHub and GitLab now say what happened and what to do next. Buttons name the action they run, and everyday contractions such as "you’re" are back. Turning off silent mode now asks you to type "turn off" instead of "release". The wording of some API error messages changed.
- Practice definitions reject unknown fields instead of silently ignoring them. Switching reviewed work types preserves the visible precondition draft, and renaming or moving a practice, or editing its criteria or evidence capture, refreshes the displayed automated review validation.
- Practice reviews accept relevant context outside the wiki and decision records added with the change.
  They recognize supported SwiftUI storage and permission requests made from the feature, including a root view.
  A valid fixed URL is not an unhandled runtime error.
  Notable dependency changes need a reason, not just a package name, and no longer receive duplicate feedback for a missing architectural rationale.
  Reviews also avoid duplicate feedback for diagnostic prints, credential exposure, and permission descriptions.
  Earlier observations keep the practice revision that judged them.
- On a practice group's page, the response you choose on an observation stays pressed while it
  saves, instead of showing your previous answer until the page catches up, and your Practice
  profile shows the same answer straight away. When the reviews loaded so far hold nothing for
  the practice you picked, the page says so and offers the earlier reviews, rather than saying no
  review has reached the practice yet.
- Practice reviews get more accurate starting points. An issue whose body begins with or mentions its title is no longer treated as empty, an unreported sub-issue count is no longer read as zero, and untested code is judged even in a project without a test target. A pull request with a single commit is judged for commit cohesion, and a linked issue the change only mentions is no longer treated as one it must confirm. The iOS practices no longer call a scaled custom font fixed, a system photo picker a library permission, or a keychain item without an explicit accessibility class unsafe. Reviewer-comment and commit-history practices are framed by what people wrote rather than by the code, and a bare approval with no comment no longer counts as reviewer speech to judge. A missing issue link is reported even when the same change also lacks a test, and "Break large work into trackable subtasks" judges largeness by independent deliverables rather than by counting items. Updated criteria are offered for each workspace to adopt; its existing criteria and history are preserved. Advisory and review-admission corrections apply when the instance is updated.
- When your account links more than one GitHub or GitLab identity, your profile, practice pages, feedback and Heph now use the identity on the instance the workspace is connected to, instead of the one you linked first. Your earlier conversations with Heph in that workspace stay listed.
- Practice reviews can store a corrected observation after its first submission was refused, without repeatedly refusing the corrected draft.
- Practice reviews get clearer guidance about what the captured record can show. A review thread whose resolution or merge time is not recorded, a manifest line that only looks like a dependency change, a Maven or XcodeGen dependency edit, or a lockfile elsewhere in the repository is presented as something to check rather than as settled. A SwiftUI image in template mode is no longer suggested as a place where untrusted input is rendered. "Log through the platform logger, not print" now judges only logger versus print. A fully captured decision record that leaves its alternatives unfinished is judged as written rather than treated as missing evidence.
- A practice review no longer treats a record that was not captured as empty, and an empty testing section no longer reads as "no way to check the change". A review also refuses fewer citations: a range copied from the change view and a repository file named by its workspace path are now recorded at the lines they name.
- Practice reviews, the practice editor and instance administration name things the way you know them,
  never by internal codes.

  - The moments a practice watches for, the evidence a review could not read and the integrations that
    report them are named in words, such as "Marked ready for review", "Code changes" and "GitHub".
  - A practice set to "Human review needed" or "Guidance only" reads as skipped for that reason on a
    review's practice list, no longer as evidence the review could not read.
  - A document is shown with the name of its Outline collection rather than the collection's link id.
  - A piece of work is named the way its provider writes it: "Pull request #1423" on GitHub, "Merge
    request !1423" on GitLab. The Work list shows that number again.
  - Why a review did not start reads the same everywhere, in plain words, whether you asked for the review
    or are reading about someone else's work.
  - The practice editor explains what to change when it cannot save a practice, naming the moment, evidence
    source or person it means, and names the person a practice judges as "Author", "Reviewer" and so on.
  - A kind of work, moment or evidence source that this version does not recognise yet is called "Other
    work", "A moment this version no longer offers" or "Another source" instead of an internal code.
  - The instance admin workspace and user tables show statuses, roles and providers in words, and an
    account with full access is an "Instance admin" in the table, the role dialog and its confirmation.
  - A Hephaestus default or offered update shows its feedback-delivery choices as sentences, and the
    catalogue filters and the practice editor say "kind of work" throughout.
  - Reviewing past work says what was reviewed rather than what was "measured".

- Practice setup keeps its work filters and catalog actions separate when space is limited, so each control can be clicked reliably.
- Precompute now resolves the Node executable before clearing its environment, so a version-manager shim cannot prevent review preparation from running.
- Practice reviews preserve the exact text of submitted evidence quotations, including indentation and line endings. Local citation checks now use the same strict text-matching rules as server admission rather than accepting altered indentation, display coordinates or substituted punctuation. Valid indented quotations are no longer damaged before submission.

  Review tools also state their durable-submission boundary: citation-format experiments are not practice observations. Time-budget reminders request only supported claims, never an observation quota.

  Source lines that resemble diff headers remain source content for evidence and secret checks, and inline feedback retains the correct source location. Citation coordinates outside the supported positive 32-bit range are rejected before matching.

- Renaming a practice keeps its identifier. Reviews reject unsupported evidence fields, and historical practice revisions cannot be assigned a new assessment fingerprint.
- Practice reviews preserve the severity of supported observations instead of silently lowering it based on the practice's name. Custom practices follow their own review criteria; feedback approval and delivery controls remain unchanged.
- Two bundled practices now judge what a change actually adds. "Ship a preview with each new view" accepts a preview that renders a new view through the screen hosting it, and no longer asks for an extra preview of a view that only starts and stops work for content that is already previewed. Navigation, toolbars and other parts such a view shows itself still need a preview. "Change dependencies deliberately" no longer reviews a change that only edits a project file's internal targets, test targets or schemes; it applies when an external dependency, its version, its source or its resolution changes. Workspaces adopt the new definitions through the usual practice update.
- Privacy information now explains the wider review context, member AI and Slack choices, private feedback, and operator-assisted person export and erasure, including remaining provider and backup copies. Operators have a complete data-protection checklist and a DPIA screen that indicates a full assessment. The revised TUM notice still requires its legal owner's approval before release.
- A host on pull-based deployment no longer fills its disk with a checkout for every release or commit it has applied. After each successful apply, it removes the checkouts and release locks it no longer needs. It keeps the release it runs, the one before it for a rollback, the tooling it runs, and any checkout that is locked with `git worktree lock` or that holds files of its own, such as an older proxy's `acme.json`. Docker volumes, and the certificates in them, are never touched. Pruning starts with the second apply after this upgrade, because that is the first apply the new reconciler makes.
- Queued practice reviews now dispatch correctly in a workspace that binds a separate model for each AI data-handling tier. Each tier's concurrency limit applies only to reviews in that tier, so a busy tier no longer holds back reviews in another one, and a second tier binding no longer stops queued reviews from being picked up.
- A push or edit made while a pull request or merge request was a draft now waits for the review that starts when it is marked Ready. That extra wait ends once the oldest waiting push or edit has waited an hour, even if the Ready review has not finished. Its own review then skips the code practices the Ready review already answered on the same commit and base, and the review details list each skipped practice with a link to the review that answered it. Practices that also read the description, commits, comments, linked issues or documents are still reviewed, as are practices only a push or edit checks. When the Ready review already answered every ready practice, the push or edit review completes without running a model and shows "Answered by an earlier review" instead of an empty result.

  The bundled practices "Include tests with the change", "Keep the test suite honest" and "Track generated artifacts only when justified" now declare the description and commits they already read as evidence.

  Workspace administrators must adopt these three evidence updates through the practice catalogue before using review reuse with existing copies. Customized practices must declare every source their criteria read. Existing practice revisions and observations are not rewritten.

- Delayed pull request and merge request updates no longer repeat practice feedback for work that was already reviewed at the same revision. Real title, description and code repairs still receive a new review after the quiet period.
- Workspace administrators can reconnect Slack from the Slack integration page to replace an unreadable or outdated token without disconnecting. Choosing the Slack workspace already connected keeps its channels, their messages and its retention settings.
- GitLab reviews use the recorded merge-request diff base rather than an advanced target branch, including legitimately empty changes. Unavailable revision objects remain explicit evidence gaps. Reviews stopped before model execution now record result processing as complete without claiming feedback was delivered.
- Recurring feedback now gives a brief reminder without promising separate guidance on your practice page.
- Captured issue mentions retain bounded source context and are identified as text candidates, including template examples. Review instructions also distinguish displayed diff annotations from exact source quotations; evidence admission remains strict.

  Issue-closure reviews distinguish current checklists and sub-issue counts from evidence of their state at closure. A current snapshot alone does not establish a historical outcome or a developer-wide pattern.

- Practice reviews retry a temporarily busy result upload rather than treating it as completed. Missing files in historical citations are reported as missing evidence instead of failed repository operations. Repository citations show the full commit identity without requiring a hover.

  Long-running repository preparation no longer loses its temporary files to stale-file cleanup.

- Reopening a saved conversation with Heph shows its earlier messages again. Previously, reloading the page or coming back to a conversation showed only Heph's greeting and the error "Couldn't load this conversation's earlier messages."
- When a worker replaces its connection to the server, the old connection is always closed. Before, it could stay open.
- Practice reviews can recover when a sandbox workspace download stops early. A stopped review can upload its result for ten minutes after its work deadline, and upload retries no longer mistake a conflict for success. Precompute cites captured records at their task-declared paths when a workspace layout changes.
- Practice reviews reject observations and refusal updates from attempts that were cancelled, retried, or reassigned while a submission was being processed. A fetch into a repository mirror is serialized against the reviews reading that mirror, so concurrent operations on one repository cannot bypass each other.
- Your review history shows when an observation was marked incorrect and why, while keeping the original result. Profile reviews refresh after an observation is corrected or restored.
- Practice reviews can correct a result before it is recorded. Each practice receives one final result per review; ambiguous repeated results are refused before feedback is prepared.
- Saving practice review coverage now keeps exactly the repositories, base branches and people you select. Changing a selection that kept some repositories or people no longer drops them or fails to save, and switching back to all repositories and all people, then to a selection again, stores the new selection.
- The review-ask deferral practice now explicitly requires a deferred ask before crediting tracked follow-up work. Fully addressed asks remain outside its review occasion.
- Failed practice reviews no longer appear completed merely because the runtime saved a draft. Admission refusals retain their recorded reason, while observations already accepted by the server remain available.
- When a review writes new practice feedback, it no longer reads the wording of earlier feedback about work that has
  changed since. It still sees that the earlier feedback was given, so new feedback is less likely to repeat claims
  about work you have already fixed. When an automatic review's note on your pull request, merge request, or issue has
  no line comments and reads word for word like the note already recorded as delivered there for you, it is not posted
  again; it is recorded as withheld, and the review's feedback for your practice page and for Heph can still be
  prepared. Two reviews of the same work finishing at the same time can still each post a note.
  While a Slack channel's consent is paused, new reviews no longer read the earlier feedback and results from its
  conversations; they read them again once the channel is resumed.
- Grouped push reviews can finish without a database lock conflict. Waiting for an earlier model turn
  to stop now uses the review's time budget, and a finished composition deadline prevents another call.

  Practice reviews retain separate duplicate-code candidates and no longer mistake a version or a
  number with a suffix for a closing issue reference. Model settings explain that reasoning support and
  defaults depend on the provider and model, with instructions available to screen readers.

  The initial review brief now counts line numbers, headings and truncation notices against its size
  limit, so newline-heavy files cannot expand the prompt beyond the configured bound.

- Review details distinguish completed result processing from feedback publication, including when feedback still awaits approval.

  Retrying result processing keeps the review status and prepared feedback up to date without requiring a page reload.

- A fully captured practice-review trace can be complete even when the review fails. Trace completeness now records finalized, closed capture with no dropped events; the review's exit status, errors and evidence-admission result remain separate. Interrupted or incomplete capture is still reported as incomplete, and historical traces retain their recorded completeness.
- Practice reviews spend fewer model calls on recordings that are refused and sent again. A refused observation now names every problem at once, with what the corrected one needs, and no longer leads the model to record a different verdict just to be accepted. A review also no longer sends the model to cite files it cannot cite, fills in what it already knows instead of refusing it, and stops a model that keeps sending an identical refused recording. In-app feedback no longer describes a pattern across your work when the only other occurrence is an earlier review of the same merge request.
- When you merge your own pull requests or merge requests, feedback about merging can now appear on your practice page when the same problem is supported by two pieces of work.
- Rebuilding the PostgreSQL, webapp and practice runtime images now carries current operating-system package updates into the shipped image, including when the build reuses registry caches.
- Sign-in sessions in your settings show dates the way the rest of Hephaestus does, and a session list that fails to load offers **Retry**.
- Silent mode no longer stops feedback from reaching a developer's own Practice profile. Silent mode
  still holds back everything that would leave the instance, such as comments on pull requests,
  merge requests and issues and feedback in conversations; the feedback about a developer's ways of working
  is still written and shows on their Practice profile.
- Slack Home reflects your current AI choice and explains when Heph is off or unavailable for you, while keeping account settings and channel-message privacy controls accessible.
- Heph checks your current AI choice and eligible mentor model before sending a Slack invitation to discuss feedback.
- Heph’s Slack replies keep distinct work links and the text of its answer intact.
- A Slack thread review now judges only the messages of the person it is about. A lapse that cites only another participant's messages is withheld. Before, a vague question or status update from one participant could become feedback for every participant of the thread.
- Every status badge in the practice administration, review and trace pages now says what it means
  when you hover or focus it, and a piece of reviewed work is named the same way on every page: its
  number, its title and where it lives.
- Text in the web app, the browser extension, emails, API errors, and the comments and messages that Hephaestus posts to Slack, GitHub and GitLab now uses short, plain sentences. The wording of some API errors and email subjects changed. A script that matches on that text must change.
- The privacy statement of the TUM-operated instance no longer mentions the retired leaderboard, leagues or Slack leaderboard digest, and describes Activity instead: counts and lists of your pull or merge requests, reviews, issues and comments, and of the review requests waiting on you or your team, shown only to members of your workspace and never ranked.
- Improve light- and dark-mode consistency in mentor controls, attachments, development sign-in and feature flags. Keep message actions visible when navigating by keyboard or using a device without hover, restore larger action targets for coarse pointers, and give unranked league icons a defined neutral color.

  Use theme-aware colors for environment indicators and merged-work previews. Let reviewed-work popovers grow with wrapped repository names instead of clipping them to an assumed row height, and give their copy action an accessible name.

  Report review-link copying as successful only after it completes, show pending and failure feedback, and retain readable work with unusable links without making it clickable. Copy repository labels as text rather than interpreting them as HTML. Let long empty-state descriptions grow without losing their actions, and announce the selected mentor vote to assistive technology.

  Keep action spacing consistent across forms, tables and mentor controls using shared button sizes. Restore the outlined sidebar action’s theme-colored border and preserve its visible keyboard focus ring.

  Keep dropdown menus within the available screen width, including the feedback menu on narrow screens.

  Set small labels, counters and badges on one shared type size instead of nine slightly different ones, so the smallest text — avatar initials and count badges among it — is legible everywhere it appears. Round small controls on one shared corner scale. Give the message editor the same surface as the composer below it in dark mode.

  Draw the dashed edge on placeholder cards and on repositories hidden from contributions — it was declared but never rendered. Bring review-activity and issue cards onto the same card look as the rest of the app, and give every search field with a leading icon the same input group, so the icon, padding and focus ring match everywhere.

  Open Heph in a side panel that behaves like every other panel: the page stays readable behind it, it takes focus, and Escape, a press outside or a swipe closes it. It is full width on a phone.

- Try again now asks Heph to answer your question again after a reply fails, instead of reporting that another reply is already in progress. The conversation keeps your question once and shows the new answer after a reload.
- The TUM privacy statement and imprint no longer contain unfinished placeholders. The privacy statement now names TUM as the controller, explains what workspace administrators decide and how your AI choice selects the models for reviews about you, and describes the retention criteria for research data and backups. It says that no error-reporting service is currently connected, and it no longer claims an ethics approval or a default cloud model.
- Copy in the web application now uses typographic apostrophes and quotation marks (’ “ ”) instead of typewriter ones. In the Outline **Add collections** dialog, the search box has focus as soon as the dialog opens, and pressing ↓ then Enter selects a collection without clicking or typing first.
- Unavailable GitHub and GitLab repositories keep their monitored work and show “Repository not found or not accessible”. After repeated unavailable responses, sync checks them once a day instead of fetching them on every pass. Restoring access resumes sync automatically; workspace admins can use Sync now to check immediately.
- Updates the HTTP client inside the practice review agent image to fix a TLS certificate validation
  bypass and a WebSocket denial of service, and updates build tooling for four further advisories. No
  operator action is required.
- Database migration and schema checks now work with strict dependency verification on fresh Gradle installations.
- The maintenance page now runs from the same signed, scanned webapp image as the application, rather than a separate unpatched Nginx image. Its files and startup remain separate from the application. Release locks select the same verified webapp version for both services.
- Prevent changed or reused provider usernames from granting another developer's workspace access, exposing their account preferences, or attributing Slack and Outline activity to them. Workspace membership responses and exports report the strongest role across linked identities while keeping the selected developer independent of role changes and newly linked accounts.

  Slack consent changes and feedback notifications use the verified developer. Suspended accounts and accounts awaiting deletion cannot start Slack mentor turns or receive Slack feedback notifications.

  Account settings preserve provider-synced profile details. When a profile must be created and its saved username now belongs to another identity on the same provider, settings report a conflict rather than changing that other developer's profile.

  Workspace admins cannot demote owners. Manual role changes and membership removals preserve the last workspace owner.

  GitHub installations no longer attach to an existing workspace solely because an account name matches. Reinstallation and automatic PAT promotion require the same recorded GitHub organization identity; personal-account and legacy workspaces without that identity stay separate. Existing installation bindings continue working across account renames. Workspace creation requires a connected SCM account, and administrator elevation cannot reveal another developer's private mentor conversations through a matching display name.

- Webhook stream monitoring finishes its active poll during shutdown before broker resources are released, avoiding polling against a closed connection.
- After a server restart, webhook events for repositories a workspace already monitors, and its Slack and Outline activity, are processed while the startup sync runs instead of after it, including events that queued up while the server was down.

  When a GitLab group is connected, Hephaestus registers the group webhook only after it has listed every project in the group and is ready to receive their events, then runs the full sync while those events are processed. If it cannot list every project or cannot get ready, it leaves the webhook unregistered, and the integration's sync status shows the webhook as missing; the next scheduled sync, or **Sync now**, tries again. A deployment with NATS disabled no longer registers GitLab group webhooks, because nothing there would receive their events.

  A group webhook that is already registered is unchanged: events for projects Hephaestus does not monitor yet, such as newly created ones, are still not picked up.

- Practice reviews now see the same labels on related issues and pull requests in a repository as on the issue under review. An unlabelled issue is recorded as having no labels rather than leaving them out.

## 0.80.0

### Minor Changes

- Signing in no longer takes you off the page you were reading: public pages open a sign-in dialog you can dismiss, and shared links and reloads still get the full sign-in page. Every sign-in and setup screen links to the instance's privacy notice and imprint, which had no footer to reach them from before. The sign-in page also loads when the server is slow to answer whether you are already signed in.

  First-time setup is now one short page. Heph introduces itself and marks off each decision as you make it, and the five paragraphs of notice text became three plain points — what Hephaestus reads, that its feedback is written by an AI model and can be wrong, and where your instance's privacy notice is. The terms you accept are one sentence beside the box: keep to the work you are entitled to see, and treat feedback as guidance for the person it is addressed to rather than an assessment to pass on. Accepting the terms and answering the research question stay separate decisions, both visible before either is answered, neither preselected, and nothing is recorded until you press **Continue**. You can change the research answer later in user settings.

  The setup screen no longer carries operator-specific text, so it reads correctly on any deployment rather than only on the one it was written for. Because the wording changed, everyone accepts it once more.

  **Operators:** the optional research question is now asked only where `HEPHAESTUS_RESEARCH_ORGANIZATION` names the organisation running the study, and that name is shown beside the choice and in account settings. Set it if you run one; leave it unset and setup is the terms alone. Configure `/imprint` and `/privacy` before upgrading — the setup screen now points at them for everything operator-specific. No data is dropped: `consent_decision.notice_sha256` only loses its `NOT NULL`, `research_organization` is added beside it, and each decision identifies its wording by notice version. Changing the organisation later asks everyone the research question again, and leaves terms acceptance alone.

- Operators can export practice-review execution and model-request traces to an OpenTelemetry collector using the optional `TRACING_OTLP_ENABLED`, `TRACING_OTLP_ENDPOINT` and `TRACING_SAMPLING_PROBABILITY` settings. Export and sampling remain off by default. Private execution archives link native request bodies to the actual requests forwarded upstream, without putting prompts, conversations or credentials in telemetry attributes.

  Timed-out review sessions now retain Pi’s final aborted response and settlement events before disposal, so an interrupted model call remains inspectable in its native transcript.

- Operators can set the optional `PRACTICE_REVIEW_EXECUTION_CAPTURE_ENABLED=true` to opt in to private practice-review execution archives for evaluation and diagnosis. Archives retain staged inputs, collected outputs, native Pi session transcripts and final provider request bodies, as operator-owned files rather than downloadable product API resources. Benchmark observers use a dedicated evaluation database role and read-only Context Fabric access; workspace-administrator credentials do not grant transcript downloads. Capture is off by default, follows Context Fabric retention, and distinguishes missing or interrupted evidence from complete capture.

  Oversized native sessions are omitted with an explicit incomplete-capture status instead of preventing review results from being collected.

- Sandbox cleanup and capacity accounting are now scoped to an installation. **Operators:** Set a distinct `SANDBOX_DOCKER_OWNER` for installations sharing a Docker daemon, and use the same value across roles sharing a database. Drain active reviews and conversations before upgrading; legacy sandbox resources are not automatically adopted.

### Patch Changes

- The instance overview's “View audit log” link now retains native link semantics for keyboard and assistive-technology users.
- Building the API contract or container class archive no longer starts server background scheduling or attempts sync-job recovery and signing-key seeding against an unavailable database. Production still validates sealed signing keys and seeds the active key at startup.
- Production profile groups now reject missing encryption keys just like the production profile itself. System-key validation is consistent for encrypted fields and JWT signing keys, including non-ASCII key lengths. Build-only profiles no longer supply placeholder secrets or run container-image bootstrap, and cannot be combined with production profiles.
- Stopping a streamed model request now cancels the upstream connection and releases queued network buffers instead of retaining a replay of the abandoned response. Practice reviews and conversations keep streaming usage accounting without retaining the whole response in memory.

  Provider stream failures and client disconnects now mark the model operation as failed in exported traces even when HTTP 200 headers were already sent. The trace preserves the committed HTTP status separately from the stream outcome.

- Server builds no longer emit avoidable serialization warnings. Request-local and managed service state remain in-process rather than being silently discarded for serialization.
- Silent mode no longer causes an exception while evaluating issue and pull-request feedback for developers’ practice pages. Recipient preferences and the remaining delivery checks still apply; external feedback remains blocked by silent mode.

  Reviews awaiting human approval now also trigger the separate checks for practice-page and conversational feedback, rather than leaving them to scheduled recovery. Those channels still enforce their own delivery policies.

- Loads optional mentor chat only for eligible signed-in users, reducing the initial application download. The rest of the application remains usable if optional mentor chat cannot load. Landing-page animations follow changes to your reduced-motion preference without reporting it as a warning.
- Container class-archive training identifies PostgreSQL without a database connection or an unnecessary explicit-dialect warning. Production database configuration is unchanged.
- Practice definitions retain validation of nested evidence and review settings without deprecated validation warnings.
- Practice reviews now record a refusal when an observation praises the harmful behaviour a practice checks for, instead of incorrectly declaring the practice inapplicable and retrying a failed review.
- Reviews whose observations all fail quoted-evidence verification are now recorded as refused instead of being retried as an unavailable server. Unverified claims remain blocked.

  Final result processing now respects that recorded refusal instead of attempting to deliver feedback that was never composed.

- HTTP request metrics cover all supported routes without accepting unbounded request paths. Starting a mentor conversation no longer produces misleading database insert-ordering warnings, and competing turns still roll back without leaving partial messages.
- Shared HTTP error diagnostics no longer repeat full upstream URLs, SQL error text, or rejected row values; structured exception types, HTTP status, and valid SQLSTATE codes remain available for troubleshooting. GitLab webhook and Outline request diagnostics no longer include raw provider responses or transport error text. Startup records expose the enabled runtime roles as queryable fields. Credential masking also covers more common provider tokens and authentication fields without replacing source-level privacy controls.
- Local evaluation instances can connect to an explicitly configured loopback SCM simulator under the E2E profile. Production endpoint restrictions remain unchanged.
- Opening a page no longer fails when the shared session check is still running as the interface remounts. Signing out still discards pending identity results, and server outages remain visible rather than being treated as a signed-out session.
- Paginated audit, observation, sync-job, and review-job responses retain their existing JSON format across framework updates.
- Server startup initializes sync subscriptions only after their service is fully constructed. Server builds use supported library APIs and type-safe provider fixtures, reducing avoidable compiler diagnostics without disabling checks.
- Practice-review guidance now distinguishes missing automated test files from evidence that a developer did not test their change. Feedback keeps internal review reasoning out of fallback comments and preserves complete sentences around abbreviations when filtering internal terminology.

  Issue-review guidance now calls for an observable triage need before recommending classification metadata, rather than treating every unlabelled task as a workflow problem.

## 0.79.0

### Minor Changes

- Retires achievements, including badges, skill trees, unlock notifications, and achievement administration. Activity history, practice feedback, leaderboards, leagues, and XP progression remain available.

  **Operators:** Remove links and integrations that use achievement pages or API endpoints, and stop sending `achievementsEnabled` in workspace feature updates. This upgrade permanently deletes stored achievement progress and the old workspace flag. Back up the database and stop all application runtime roles before upgrading; older versions must not run against the upgraded schema.

- Practice reviews and precomputed analysis use the input locations declared by each task instead of assuming a fixed folder layout. Precomputed analysis also supports script paths containing URL-special characters such as `#`.

  Precomputed analysis now has a whole-stage deadline and a per-file output limit, so a stuck or excessively noisy script can fall back to review without precomputed hints.

### Patch Changes

- Repository collaborator permissions now sync again. Workspaces whose repositories use collaborator permissions saw the sync abort partway with a tenancy error, leaving the permissions Hephaestus held for that repository stale until the next full resync.
- Source builds now fail when static analysis cannot finish, instead of accepting an incomplete check as a pass.

  Source builds also reject missing dependency locks instead of silently resolving unpinned dependencies.

  API contract generation no longer starts scheduled background jobs or pulls container images.
  Scheduling now respects the runtime-role switch even with Spring Modulith on the classpath.

- The migration guide's current release lookup, compatibility policy, documentation and help links now point directly to the current repository and documentation site. Historical release image locations and signing identities remain unchanged.
- Container builds no longer wait for an unavailable database during startup optimization. Production startup continues to reject unsealed signing keys.
- The build no longer resolves a vulnerable `graphql-java` or `handlebars` while generating provider clients. Neither reached a running Hephaestus — they are used only to generate code at build time — so no deployment is affected.
- Source builds now use a verified Gradle wrapper, reuse unchanged compilation outputs, and select server tests explicitly by tier. Release images continue to use the same packaged application verified by the API and browser checks. Existing deployments require no configuration changes.
- An instance whose NATS server URI is blank or missing its `nats://` scheme now starts far enough to print the configuration readiness report that names the setting, instead of stopping on an internal error that said nothing about which value was wrong. The URI is required of the server and webhook roles, and the shipped default is blank, so this was every first production start of those roles that had not set it yet. A NATS URI whose scheme is written in capitals is also no longer reported as needing action, since the client accepts it.
- Updates the server's bundled Bouncy Castle cryptography library to fix [CVE-2026-8149](https://github.com/advisories/GHSA-mx76-r943-rf8g). No configuration changes are required.
- A preview deployment's header badge now says which pull request it is of, and links to it. Every preview called itself "Preview", so a browser tab open on one gave no way to tell which change it was showing, or to get back to the pull request it came from.
- A host that has not been promoted yet now says so. The deployment reconciler reported the missing channel as an unhandled error, so the first thing a new self-hosted instance logged was a stack trace rather than the sentence naming the environment and the workflow that publishes it.
- Startup now derives the abandoned mentor-turn cleanup window from the maximum allowed turn duration instead of reporting the built-in default as unsafe. Explicitly configured windows still cannot interrupt a turn that is allowed to run.
- Signing out works again. The browser could not find the CSRF token the server requires, so the server rejected the request and the app reported that it could not confirm the sign-out. Other actions that change something were rejected the same way. Instances that never set `XSRF_COOKIE_NAME`, which is every instance following the shipped configuration, were affected.
- Stay signed in across breaks with a default 24-hour renewable cookie and a fixed 7-day sign-in limit. Sensitive actions still require a recent sign-in. Tabs coordinate session renewal, and temporary renewal failures no longer redirect you to sign-in. Explicit operator timeout overrides remain unchanged.

  Cookie-authenticated actions now consistently require CSRF protection, including when a bearer header is also present.

  Failed sign-out now reports an error instead of appearing successful. Impersonation changes coordinate with session renewal, and revoked sessions no longer prevent the sign-in page from listing providers.

  Sessions that end during renewal now return an authentication refusal instead of reporting success.

- The workspace isolation check is exact about which single-row statements it exempts. A statement whose key predicates sat behind a SQL comment, or whose assignment read from a second table, could be treated as addressing one keyed row when it did not. Both keyed exemptions are now held to the same rule: every assignment must be a bound parameter. No released version exempted these shapes.
- Worker-only deployments now reclaim idle mentor sessions and orphaned sandbox resources periodically. Stalled writes to a mentor runtime are now interrupted by the configured timeout, even while Docker cleanup is waiting for a response. Generating the API contract no longer runs sandbox cleanup against the local Docker daemon.

## 0.78.0

### Minor Changes

- Require PostgreSQL 18 and initialize new databases from a compact v0.77.4 baseline instead of replaying the full migration history.

  **Operators:** If you run PostgreSQL 17, complete the documented PostgreSQL 18 upgrade using v0.77.4 before installing this release. All existing installations must back up their database, verify the v0.77.4 cut-point, and synchronize the baseline before starting this release. Fresh installations initialize automatically.

### Patch Changes

- Account exports now record a failed attempt after a database transaction rolls back, instead of remaining queued or processing when generation fails. Successful exports are counted only after their data commits.
- Stops a sync started in one workspace from appearing to run in another. Switching workspace kept the integration overview's cards mounted, so a sync the new workspace had never asked for could still show as pending on the matching integration.

  The certificate migration in the pull-based deployment guide no longer risks the certificates a host is already serving: the copy refuses when the volume already holds an ACME store, instead of overwriting it and warning about it afterwards.

- GitLab sign-in options show the GitLab icon even when their login provider has a custom registration name.
- Practice reviews no longer treat a substantive issue body as a repetition of its title solely because the title is missing, empty, or contains no Latin letters or digits.
- Short practice-review timeouts now reserve time for the review to finish and save its result before the sandbox deadline, instead of extending the work budget beyond the available shutdown time.
- Updates the cryptography libraries used for secure Docker connections to maintained releases without requiring operator configuration changes.
- Release a mentor conversation promptly when its browser connection closes before the response starts, so a new message does not wait for an inactive turn to time out.
- Practice reviews continue when a preparation step fails. Completed observations are preserved, and practices that could not be reviewed remain explicitly unevaluated.
- Profiles now show a retry action when workspace settings or activity cannot load, instead of silently showing missing activity. The loaded developer profile remains visible.

  Changing an activity filter now shows loading placeholders instead of presenting the previous range’s results under the new selection.

- Workspace administrators can replace GitHub and GitLab personal access tokens directly from the integration page, restoring connections whose stored token can no longer be read without removing repositories or synced work.
- Outline connection forms no longer carry a previously entered server URL or token into another workspace or a new connection.
- Keeps the recovery pass for practices nothing observed when the first pass runs long. The pass that retries them was being given the review time left unspent, which is none after an overrun — so on exactly the slow reviews where practices are most likely still unobserved, no retry ran at all, even with minutes left before the review's deadline. It now keeps the share reserved for it whenever that time genuinely exists, and is skipped only when it does not.
- Practice reviews no longer start another analysis or composition turn after its available time has expired. Admitted observations remain available for delivery if feedback composition cannot start or finish.
- Practice review output archives reject nested path traversal and ambiguous file paths.
- Keep review requests and profile data tied to the work and developer currently open, even when you navigate while a request is running. Bookmarked practice-group pages now respect disabled practice reviews, filters preserve your scroll position and bookmarked custom dates survive Back navigation, and responding to feedback refreshes the group's cached review filters.
- Active sessions renew reliably when you resume activity after an idle renewal check. Inactive sessions still expire normally.
- Protects instances with API documentation enabled against unbounded locale-cache growth. API documentation remains disabled by default, and no operator configuration change is required.
- Keeps unhighlighted code in practice feedback and legal pages readable in light and dark themes while preserving line wrapping. Updates interface icons and motion dependencies without changing operator configuration.
- Opening a bookmarked leaderboard interval or using Back preserves its exact dates instead of silently resetting them. Custom dates near weekly and monthly boundaries remain editable, and All time is recognized consistently across time zones.
- Practice review activity no longer reports an all-clear when a completed review has no record of whether it reached a practice. Existing observations remain visible, and missing coverage is explained separately from practices the review explicitly did not reach.
- Switching workspaces now resets integration job-history pages and pending form state. A token replacement still refreshes the workspace it was submitted for, without disabling another workspace's token form or showing its previous job history.

## 0.77.4

### Patch Changes

- Removes the review activity surface from workspaces that do not run practice reviews. The sidebar entry no longer appears, and a link kept from before — or from another workspace — lands on the workspace home instead of a page whose only content would be an explanation of its own emptiness.

## 0.77.3

### Patch Changes

- Stops workspaces that do not run practice reviews being told practices are merely unconfigured. A profile no longer shows an empty "practice groups" section when practice reviews are off, and the review activity page now says practice reviews are off — rather than suggesting the work simply has not synced yet, which was the one explanation it offered for silence.

  On a phone, a contributor's league tier now sits beside their name instead of on a row of its own below the profile.

## 0.77.2

### Patch Changes

- Fixes teams and leaderboard pages failing to load on instances with synced labels. The tenancy self-check treats a keyed fetch as safe, but did not recognise the batched form Hibernate emits when it fills several repositories' label collections in one round trip, so it rejected the query and the request failed. Workspace isolation is unchanged — the rejected query was already pinned to keys the caller held.

## 0.77.1

### Patch Changes

- A release no longer waits behind an unapproved production deployment. The approval for production
  used to sit inside the same run that serialises tag promotion, so a release nobody approved held
  that lock and every later release queued behind it without starting — for two days, in a state the
  default run listing does not show. The lock now covers only the promotion of the version, series and
  latest tags.
- An instance that used the mentor before its chat storage changed can now upgrade without a
  hand-run migration. The upgrade previously stopped at a step that refuses to remove the old
  chat-parts table while it still holds rows, and nothing ever emptied it, so the application stayed
  down on exactly the installations that had chat history. The history itself is carried onto the
  message, as that step always intended.
- Keeps the edge proxy's TLS certificates across deployments. They were stored next to the Compose file, which on a pull-based host is replaced with every release, so each deployment re-issued every certificate and a handful of deployments in one week were enough for Let's Encrypt to start refusing — leaving the site on an untrusted certificate. Certificates now live in their own volume and survive upgrades.

  An instance that already serves TLS from the bundled proxy issues its certificates once more on the first start after this upgrade, which needs nothing from you. To skip even that, copy `acme.json` out of the `letsencrypt` directory beside your Compose files into the new `proxy_letsencrypt` volume before starting.

## 0.77.0

### Minor Changes

- Staging now follows the default branch instead of waiting for a release, so a merge reaches it in
  minutes rather than sitting undeployed until someone cuts a version. Its channel names the commit
  and the images to run, each pinned by digest and each required to carry this repository's build
  provenance, so nothing runs there that a release would not have been allowed to run.

  Releases are unchanged and remain how production is promoted. A release no longer promotes staging:
  it re-tags the images of a commit staging has already been running, so there is nothing left to
  rehearse. To hold an environment on what it has, freeze its channel.

- Both audit viewers now show when an instance admin acted in a workspace they are not a member of. Instance admins have always been able to open any active workspace with admin rights without joining it; that access was simply invisible on the audit trails. Each such access window is now recorded as a "Workspace reached as instance admin" event in the sign-in audit log, and every settings change made that way is marked "Elevated" in the settings audit log — in the instance-wide console and in each workspace's own, so a workspace admin can see it too. The CSV export of the sign-in audit log gains a final `elevated_via_instance_admin` column; it is appended after the existing columns, so a spreadsheet or script that reads the export by column position keeps working. Events recorded before this release are unmarked, which means "no elevation recorded" rather than "the person was a member".
- Deleting your account now also deletes the product feedback you sent and the survey answers or dismissals you gave. They used to survive account deletion: the deleted account is kept as an empty placeholder, so the database cleanup that should have removed them never ran.

  **Operators:** the upgrade permanently deletes the product-feedback submissions and survey answers of accounts that were already deleted. It runs once, as part of the database migration, and cannot be undone — export them or take a database backup first if you need to keep them.

- Sensitive instance-admin actions now ask an administrator to confirm access when their last sign-in
  is more than five minutes old: changing an account's role, forcing an account out of every session,
  starting an impersonation, changing a login provider, and registering or removing an LLM connection.
  Linking a new identity to an account asks the same of every user, because a new link is a permanent
  second way in. A stolen admin session is therefore only useful for a few minutes, and every refused
  attempt appears on the audit trail.

  Confirming access uses a provider the account is already linked to, and the action is never replayed
  afterwards — review it and submit it again. Set `HEPHAESTUS_AUTH_STEP_UP_MAX_AGE` to change the
  window. This is a local confirmation, not multi-factor authentication: an identity provider that
  still holds a session may complete it without asking for anything, so enforce MFA at the provider.

- Issue practice reviews now react to a title, description, label, assignment, milestone or reopen change on GitHub and GitLab, and to a native issue type change on GitHub — where before only a new label did. Closing an issue again after reopening it is now reviewed again too, instead of only the first close being. Practices already bound to the labelled occasion move to the wider one automatically on upgrade, keeping their customisations. Expect issue reviews to run more often: each round of triage that changes what a practice can read occasions its own review, there is no delay that batches a burst of edits into one, and the first backfill campaign after the upgrade reviews each already-closed issue once more. Locking an issue, pinning it, or editing a due date, weight or time estimate occasions nothing, and a replayed event or a return to an issue state already reviewed no longer starts another review.
- Docker sandbox settings now live under `hephaestus.sandbox.docker.*`. Interactive sessions use the configured Docker connection rather than an inherited Docker context.

  **Operators:** Rename custom Spring property overrides and replace `SANDBOX_TLS_VERIFY` and `SANDBOX_CONTAINER_RUNTIME` with `SANDBOX_DOCKER_TLS_VERIFY` and `SANDBOX_DOCKER_CONTAINER_RUNTIME`. TLS verification requires an explicit certificate directory. Removed names have no aliases: a worker-role process refuses to start while any of them is still set. Follow the migration guide before upgrading. The Docker host environment variable and gateway port are unchanged.

### Patch Changes

- A review no longer discards a finding for writing a quoted line without the change marker or the
  indentation in front of it. The line it names still has to be the line it read, on the same side of
  the change; only the leading whitespace is forgiven.
- A review no longer discards its own finding for copying a line exactly as the change displays it. The
  diff a review reads prints a line number in front of every line, and quoting that back was the most
  common reason an observation was thrown away — on one repository, a median of three per review, and
  up to fourteen. The quote still has to be the line the citation names.
- A review transcript now says why a model turn failed instead of only that it stopped, and reports the
  provider retries the run rode out. A review that gave up because its provider kept refusing can be
  told apart from one that simply had nothing to say.
- A practice review that has finished its work no longer throws it away when the server it reports to
  does not answer for a moment. It waits and tries again for a few seconds instead of ending with
  nothing to show for the review it just did.
- Listing a workspace's agent jobs no longer reads every review transcript into the server's memory to
  throw it away. A page of a hundred jobs cost tens of megabytes of heap per request and grew with how
  much each review had to say; it now reads only what the listing shows. The delivery-recovery sweep
  reads a job whole only for the delivery it actually re-attempts.
- A practice review no longer loses a whole practice when its model provider is briefly overloaded. A
  failed model turn is now repeated for just over two minutes before the review gives that practice up,
  where it previously stopped after about fourteen seconds and reported the practice as unevaluated.
- When a review quotes a line that is not in the change it is reviewing, the run now records which part
  was wrong: the line number, the side of the diff, or the text itself. The quote is still checked
  against the change exactly as before; only the explanation is new, and it is what lets a review
  correct itself instead of dropping the practice.
- A practice review's log now names every observation it refused to record, and why. A review that was
  refused all of them read exactly like one that found nothing, so the difference could not be seen
  from the outside.
- A practice review of a very large change no longer finishes with nothing to say. A review could spend
  everything it had reading and record none of what it had already worked out. It is now asked to write
  down what it has settled while it still has room to, and asked again as that room runs out.
- A practice review whose work finished while the server was being restarted now runs again instead of
  ending with nothing. The sandbox can only reach the server at the address it had when the review
  started, so a server that comes back elsewhere is unreachable for the rest of that run. The review is
  queued for another attempt unless its observations did reach the server, in which case they are
  already on record, and what the first attempt reported about itself stays on record either way.
- A practice review that does not get to every practice now reports the practices it did reach, instead
  of being thrown away whole. What it could not get to is recorded as unevaluated on the developer's
  page, and a review in that state never reports that there was nothing to find, because that would be a
  claim about work it never looked at.
- A review that reads a change and finds none of its practices in it is no longer thrown away. That
  outcome was treated as a sign that the review had been handed an empty change, so the whole review was
  refused and the developer's practice page kept no record of it. A review is only refused now when it
  never quoted the change at all.
- A practice review that recorded nothing because the model stopped answering now runs again, instead
  of being recorded as a review that found nothing. A restart or a provider outage then costs a delay
  rather than the review, and the run says how many calls went unanswered. A review that reached some
  of its practices still delivers what it reached, as before.
- A practice review can now use its whole time budget when it needs it. Part of that budget was held
  back even while the review was running short of time, so a review could end with practices unreviewed
  and deliver no feedback at all, minutes of its budget unspent. A review that needs a second pass now
  holds its sandbox for the full budget, so those reviews take longer and cost more model time than
  before.
- A practice review's transcript is now kept whole, so what a review actually did can be read back. Only
  its ending was stored, and that ending was itself collected from the last few hundred lines the run
  printed, so what the review was asked, what it read and what it was refused had been thrown away before
  anyone could look. A run large enough to threaten the server now keeps its beginning and its ending with
  a line between them naming exactly how much is missing, and collection that gives up early says so
  rather than stopping quietly. Transcripts take correspondingly more room until retention clears them, on
  the schedule it always did.
- A practice review that succeeds no longer logs a validation failure. Every review that recorded
  observations wrote one, so the first line an operator read when a review looked wrong pointed away
  from the real problem.
- A worker no longer claims practice reviews its sandbox cannot start. When a host allows fewer
  containers than the worker's review capacity, the worker could pick up a review, fail to start it and
  put it back, logging a warning each time; a queued review waited behind that churn instead of running.
  A claim interrupted by a database error no longer retires one of that worker's review slots until
  the next restart.
- The container that runs a practice review no longer carries a package manager, so nothing in it can
  install software while a review is running.
- A review whose observations Hephaestus will not record now ends with that reason on the run, instead
  of failing as an internal error with nothing to show. The reason appears in the run's transcript and
  on the run itself, and the review stops rather than re-submitting what the server has already
  declined.
- Feedback on a change with nothing to fix now says what the review saw, rather than how it searched.
  Where a line used to read "I walked all six sink classes across every added line", it now reads
  "Added lines reduce external values to booleans; none reach a sink". The reasoning behind each
  observation is still recorded with the review.
- A practice review interrupted mid-run can start again. Restarting the application while reviews were
  running left each one's isolated network behind, and because a review's network is named after the
  review, every later attempt was refused for a name already in use. Those reviews spent every attempt
  they had on the same refusal and ended as failed without producing feedback. A review now clears the
  network its interrupted run left behind.
- An observation on your practice page now names what the review saw. A summary of a single word, such
  as "Test", sat above the practice's own name and told you nothing about the work; a short phrase is
  recorded there instead.
- A practice page no longer reports a practice as assessed and clean while its review is still running,
  or after that review has died. Both now say what is actually true of the run: one is under way, the
  other did not finish.
- The workspace wizard no longer offers GitHub App setup when its installation URL is blank.
- Serving an instance on more than one hostname is now entirely the reverse proxy's job: the extra
  names, their shared certificate, and the redirect that sends a browser back to `APP_HOSTNAME` are all
  configured in one place. An instance that names a single hostname routes and serves exactly as
  before, and one fronted by a proxy that does not read this stack's routing configuration answers on
  whatever names that proxy sends it — configure the extra names and their redirect there instead.
- Repository and release links now open Hephaestus in the hephaestus-build organization, and contributor credits are fetched directly from the transferred repository. New default workspaces monitor the transferred Hephaestus repository while continuing to monitor Artemis in ls1intum.
- Signing in for the first time works again. A new account was shown "Something went wrong" instead of
  the transparency notice: the server withholds everything until the notice is answered, and the page
  you land on after signing in asked for your workspaces before asking for the notice. That page now
  sends you to the notice like every other page already did, and the address bar stays on the page you
  were opening, so the notice reads as that page pausing rather than a detour.

  The notice itself is easier to answer: a short summary you can scroll, the required acceptance and
  the optional research choice clearly separated, and a way to sign out if you would rather not accept.
  The sign-in page is shorter, while still saying — before you sign in — that doing so shares your
  provider identity.

- A host that follows the default branch no longer restarts its database on every apply. The
  PostgreSQL image is rebuilt for every commit, so each apply used to bring the database container
  back up under a new image, dropping every connection for minutes, failing the practice reviews in
  flight and answering 503 meanwhile. The host now carries the PostgreSQL image it runs across
  applies. It takes the commit's image when that commit changes what the image is built from, and
  otherwise on the first apply of a new day, so the security updates the rebuild carries still reach
  the host within a day. Promote with **refresh-database-image** to take a commit's image at once. A
  release still applies exactly the images it was signed with.
- Practice-review diff summaries no longer misdescribe a changed file whose path contains unusual characters or a quoted rename.
- Issue metadata edits now wait briefly for triage to settle before starting a practice review, instead of spending a review on every intermediate snapshot. Pending updates survive server restarts, duplicate deliveries do not extend the delay, and queued reviews refuse metadata that changed after admission. Review activity explains coalesced updates, and operators can count deferred and duplicate occasions.

  Previously queued issue-update reviews without a recorded admission revision stop safely rather than guessing which metadata they were meant to review. A manual review can be requested if needed.

  A review that was rolled back is no longer written to the logs as if it had started.

- Restores the timeouts the bundled edge applies to the application server, so a backend that accepts a connection but never answers releases the browser with an error page instead of leaving requests and mentor chat streams hanging indefinitely. A host that keeps itself on its channel now starts the stacks in the order the migration requires, converges again when you promote the release it already runs, and no longer refuses to retry after a partly-applied deploy. Rolling back to a release published before GitHub offered immutable tags works again.
- An integration whose stored token cannot be read now tells a workspace administrator to store a replacement personal access token, instead of naming an API surface the console has no form for.

  The credential key rotation runbook's statement for clearing a quarantined GitHub App credential now matches the key version and quarantine time you listed, so it cannot null out a credential that was reconnected between the listing and the statement.

- The TUM-operated instance is now addressed as `hephaestus.build`. The imprint, the privacy
  statement, the in-app footer links, `security.txt` and the documentation all name it, and the older
  `hephaestus.aet.cit.tum.de` address continues to reach the same instance. Source links follow the
  repository to the `hephaestus-build` organisation; images and signatures for releases cut before the
  move keep their original namespace and signing identity, so verifying an older release is unchanged.
- Live GitHub and GitLab events no longer start practice reviews while the work is marked as deleted upstream. The occasion stays visible as pending and can be retried if an ordinary sync restores the work, within the existing retry deadline.
- Once a host that pulls its own releases applies a release that carries this change, it runs that
  release's deployment tooling and keeps its two systemd units matching it, so applying a release
  also brings the tooling forward — a host whose tooling had fallen behind previously failed every run
  until an operator logged in and updated it by hand. The tooling an operator installs or upgrades by
  hand, and releases older than this change, are the exceptions: the host keeps the tooling it has
  while running one. A host installed before this release needs the one-time upgrade steps in the
  pull-based deployment guide.
- An instance now sends `Strict-Transport-Security` whatever proxy sits in front of it. The header was
  attached to the reverse proxy shipped with Hephaestus, so a deployment fronted by a different proxy —
  a PaaS, or an existing ingress — served without it, and the omission was easy to miss because every
  other security header comes from the responses themselves. Nothing changes for a deployment that uses
  the bundled proxy.
- Impersonating an account now ends when it should. It cannot outlive the operator's own session, it
  ends as soon as the operator stops being an instance administrator, and it ends if the account being
  impersonated is promoted to instance administrator — the case an operator could previously reach only
  by starting over. The time-box running out or the target being promoted return the operator to their
  own session and are recorded in the audit viewer as the end of the impersonation, with the reason; the
  operator's own session ending or the operator no longer being an instance administrator end the
  impersonation outright.

  Leaving an impersonation that has already ended is now refused instead of quietly handing back a
  session, and an ordinary session can no longer be renewed past its absolute lifetime.

- Issue updates are reviewed again. Since updates to an issue began being grouped into a single review,
  every one of them was refused as it was recorded and then dropped, so no practice review ever ran for
  it. Nothing already stored changes, and the next update to an issue is picked up normally.
- Removing a label from an issue or pull request no longer fails the sync that noticed it. Workspace
  isolation had rejected the statement that unlinks a label, so a repository whose labels changed
  upstream stopped following them.
- A developer's projected league change loads even when an account outside your workspace uses the
  same login on another provider. The league looks at the developer who is a member of your
  workspace, not at whoever else shares their login.
- A login-provider change that the database refuses no longer appears in the audit viewer as if it had
  succeeded. Moving a provider onto a base URL another provider already uses is rejected, and the
  rejection now happens before the change is recorded, so the trail matches what the instance actually
  has configured.
- The transparency notice now interrupts the page you were opening instead of taking you somewhere
  else: the address bar keeps the page you asked for while you answer, and you land back on it. And if
  the notice itself cannot be loaded, you keep working on the page rather than meeting an error screen
  — the server still withholds anything that needs your answer.
- Practice reviews can search the reviewed work again. The search their sandbox offered relied on a
  program the sandbox does not allow to run, so every search failed and observers could only read
  files one at a time.
- Practice reviews and Heph conversations complete again on the current agent image. The previous fix
  let a review start, but every model turn still failed inside its sandbox before any practice was
  evaluated.
- Practice reviews and Heph conversations complete instead of stopping at their first tool call.
- A repository checkout whose remote configuration became unusable is rebuilt on the next sync; a repository that no longer exists upstream is reported, not rebuilt.
- A practice review whose results cannot be read back is now reported as failed instead of as a review
  that found nothing. Results are capped at 50 MiB in total, 10 MiB per file and 10,000 files, and a
  result file's name is limited to 100 characters including its folder; a review that passes a cap, or
  whose results come back damaged, fails rather than reporting a partial answer. A review interrupted
  by the container host while its results were being read is retried, since that one can succeed on a
  second attempt.

  A symbolic link inside a repository under review is no longer followed when the work is handed to the
  reviewing container, so a link is left out rather than pulling in whatever it points at.

- Feedback about a code review you left is now addressed to you rather than to the author of the pull request when the review had to be retried after a pause, such as a spent budget or an inactive workspace.
- Pending practice reviews no longer run after reconciliation marks their issue, pull request, or merge request as deleted upstream. They resume automatically if a later sync finds the work again.
- A hardcoded credential committed in a package named `example` or `sample` — the placeholder package
  most JVM projects are generated with — is no longer read as sample code. Those words counted as a
  directory of samples wherever they sat in a path, so a credential in ordinary application code was
  reduced to a minor suggestion, and a review with other suggestions to make could leave it out of the
  comment entirely. A credential in an `examples/` or `samples/` directory is still a minor suggestion.
- The self-host setup script no longer generates an encryption key on a host that already has a
  Hephaestus database, and stops rather than guess when Docker cannot say whether one exists. A
  generated key made every stored integration credential unreadable without warning; setup now names
  the key to carry over, and the pull-based deployment guide says which settings a host keeps when it
  moves.
- A practice review shares what it read about a change with every practice it then checks. The step that
  does that reading was being cut off before it could answer, so most reviews threw it away and each
  practice started from nothing: the review spent its time re-reading the same change and had less to
  say at the end of it.
- Writing a personal access token to a workspace whose GitHub connection is an App installation, or reading a credential the server's current keys cannot decrypt, now answers with the conflict that names the connection's state instead of an internal server error.
- Practice reviews no longer treat missing or upstream-deleted issues, pull requests, merge requests and their discussions as empty work: the review stops with the work reported unavailable instead of producing feedback about a change nobody can open. New feedback checks that its reviewed work is still available before it is delivered, on the work itself, on the practice page and in conversation, including feedback prepared for a conversation in advance. Previously delivered feedback remains in your history, subject to access and privacy controls.
- A stored integration credential that none of the server's configured encryption keys can read is
  now shown for what it is. When the key version itself is missing from the server's configuration,
  the request fails as a configuration fault instead, as the operator guide explains. The workspace's integration pages say the stored token cannot be read and what to
  do, and a request that needs the credential answers with that same explanation instead of a generic
  server error. Replacing the credential clears it.
- A worker's log no longer fills with warnings about the heartbeats its own hub sends. The hub answers
  every capacity report with a heartbeat to keep an idle control channel alive, and the worker was
  reporting each one as a protocol violation, roughly three warnings a minute per worker.
- A workspace page no longer fails when one of its stored integration credentials cannot be read with
  the running encryption key: the page reports whether a token is stored without decrypting it. A
  developer's profile and their projected league change load again; both had stopped with an error
  after workspace isolation started rejecting their queries.

## 0.76.0

### Minor Changes

- Operators can now alert on privacy-job outcomes: account erasure, export generation, export expiry and LLM usage retention each publish success, failure and affected-row counters. A retention pass that runs out of its time budget with rows still expired reports `incomplete` rather than success, so a sweep that never catches up is visible.

  LLM usage accounting is no longer kept indefinitely — rows become eligible for deletion 400 days after they were recorded by default, and a daily sweep removes them in batches. The public privacy statement and the record of processing document the window.

  **Operators:** the first sweep after upgrade begins deleting usage rows older than the window, and further sweeps continue until the backlog is gone. If your accounting obligations require longer, set `HEPHAESTUS_LLM_USAGE_RETENTION` before upgrading.

- Hosts can now keep themselves on a release instead of being deployed to. A host polls a channel naming the release it should run, verifies the release signature and the channel's own signature itself, and applies the digest-pinned stacks — so no deployment credential, and no way in to the machine, has to exist anywhere else. A failed upgrade stops and reports failure for host monitoring rather than rolling back, because schema changes only ever move forward.

  Nothing changes until you install the units in `docker/self-host/systemd/`. If you do, set up the staleness alert the guide describes before relying on it: a host that stops updating is quiet, and that alert is what makes it loud.

- An instance can now answer on more than one hostname. Set `APP_HOST_MATCH` to a matcher naming
  **every** hostname it should answer on, `APP_HOSTNAME` included — the matcher replaces the default
  rather than adding to it, so a hostname left out of it stops being served and drops out of the
  certificate. All the names in it are served and covered by the same certificate, which is what makes
  a move to a new domain possible without the old one going dark:

  ```
  APP_HOST_MATCH=Host(`new.example.com`) || Host(`old.example.com`)
  ```

  `APP_HOSTNAME` stays the instance's single origin: the SPA, the API and the auth issuer are all
  configured for it, so a browser arriving on any other name is redirected there and the app is only
  ever loaded from one host. The OAuth callback URLs stay on `APP_HOSTNAME` alone. An instance with a
  single hostname needs no matcher and behaves exactly as before.

- **Operators:** Worker sandboxes now reach a dedicated sandbox gateway on `SANDBOX_API_PORT` (default `8081`), which serves only the sandbox capabilities and answers every other path with an empty `404`. Worker containers bind their HTTP and management endpoints to loopback, so sandboxes reach them only through the gateway. `SANDBOX_API_REQUESTS_PER_MINUTE` caps each authenticated sandbox and `SANDBOX_API_MAX_REQUEST_BYTES` caps the request bodies it accepts.

### Patch Changes

- Credential key rotation now quarantines and reports undecryptable integration credentials while continuing to rotate healthy connections. The rotation guide explains how operators identify, recover, or replace affected credentials.
- Heph no longer uses issues or pull requests that were deleted upstream, and asking for a practice review of deleted work now says so instead of starting one. Leaderboard scores, profile counts and the practice feedback you already received are unchanged: they are a record of what happened, not of the work's current state.
- Pull-request previews start again. The application refuses to talk to a database it cannot recognise
  as local over an unencrypted connection, and a preview's database answers to a per-pull-request name
  rather than the one on that list, so every preview's application server failed to start and retried
  until the deployment was reported as failed. Previews now declare that their database is a sibling
  container on the deployment's own private network, which is the trust every other stack already has.
- Switching workspaces no longer carries a page that belongs to the workspace you are leaving — a conversation, a person or a practice opens the new workspace's home page instead, with a note explaining why. A page option that names something in the workspace you are leaving, such as a team filter, is cleared. A link to a workspace you can no longer access opens a workspace you can. Hephaestus opens your first workspace when you sign in rather than the one you last used.
- The application and webhook stacks now carry their own request-body limits, so they work with an existing Traefik edge without depending on the bundled proxy stack. Required deployment secrets are now rejected during stack rendering instead of after containers start.

## 0.75.2

### Patch Changes

- The single-host Compose topology now persists each webhook and integration-sync event before the
  broker acknowledges it, closing the periodic-sync loss window during an unclean shutdown. This
  trades some ingest throughput and latency for stronger durability; no operator action is required.
- Practice reviews now recognize native issue types as triage metadata instead of asking for a
  duplicate type label.
- Workspaces can again adopt, create, and edit practices. Existing practices keep working, and failed writes did not lose or partially save data.

## 0.75.1

### Patch Changes

- Dependencies in the agent image that runs practice reviews could be less than three days old,
  escaping the release-age floor every other Hephaestus dependency is held to. The image now applies
  that floor and verifies it while it builds.
- The reference multi-host stack now deploys instead of stopping with `service "webhook-server"
  depends on undefined service "postgres": invalid compose project`. That deployment brings the proxy,
  core and app stacks up as three separate Compose projects, and the core stack had been asking Compose
  to start the webhook receiver after a database that belongs to the app stack — an order Compose
  cannot honour across projects, and one that made the core stack refuse to render at all. The receiver
  reaches the database over the shared network as it always did, and retries until it answers. The
  single-host install is unaffected: it runs everything as one project and still starts the receiver
  after the database. Nothing to set on either — deploy or upgrade as usual.
- A fresh self-host install now starts instead of crash-looping with
  `hephaestus.security.prior-credential-encryption-key and prior-credential-encryption-key-version must
  be configured together`. The stack passes both credential-rotation variables through empty when you
  have not set them, and Hephaestus was reading one empty value as a half-finished key rotation; an
  empty value now means what you meant by it — not configured. Finishing a rotation by clearing the
  prior key and its version works the same way. Setting only one of the two is still refused at
  startup, so a rotation cannot half-apply and leave stored credentials unreadable.
- A fresh self-host install now starts instead of stopping with `required variable NATS_USERNAME is
  missing a value`: `setup.sh` generates the message-broker credentials alongside the database password
  and the other internal secrets. Upgrading an existing installation picks them up by rerunning
  `docker/self-host/setup.sh`, which leaves every value you already set untouched.
- The webhook receiver in a self-host install now starts instead of crash-looping with
  `hephaestus.agent.image.reference must be digest-pinned`, so incoming pull request, issue and chat
  events are received again. The stack was handing the verified release lock's agent image digest to
  the API server and the worker but not to the receiver, which fell back to naming that image by tag —
  and Hephaestus refuses a tag there, because the tag can move to an image built from a different
  commit than the one you installed. Every container now reads the same digest from the lock. Nothing
  to set: reinstall or upgrade as usual.
- Hephaestus now serves HTTP on Apache Tomcat 11.0.25. The previous release line could apply a
  security constraint written for a longer path ahead of a stricter one covering a shorter path
  beneath it, letting a request reach a page the constraint was meant to close; it could also let a
  redirect after a sign-in form skip a method restriction, and let one DIGEST-authenticated request be
  replayed. No action on upgrade — the server picks the new version up with the image.

## 0.75.0

### Minor Changes

- Your practice feedback now lists every practice your workspace reviews, not only the ones that raised something. A practice with nothing to report says which kind of nothing it is: either no review has reached it yet, or the reviews ran and your work offered no relevant occasion. Those are different answers to "how am I doing here", and until now both looked like an absent row. Practices with actual feedback still come first, worst first; the quiet ones sort to the end.

  A group's standing is now read straight off its practices, including the quiet ones, so the summary at the top of a group and the practices beneath it can no longer tell different stories.

- Deciding whether to adopt a practice now starts with why the habit matters, not with the rule the reviewer follows. The rule is still there, under **How it decides**, next to what the practice reads and what it measures first — but it is written for the model that applies it, runs to several thousand characters, and is not what you need in order to choose.

  The library list carries each practice's reason too, so you can work through the catalog without opening every entry to find out what it is for.

- Instance administrators can publish workspace-targeted surveys and review survey responses and product feedback
  without sending data to an external analytics service. Contributors can send feedback, respond to surveys, or
  permanently dismiss them; submissions remain in the instance database.

  **Operators:** the PostHog integration is removed entirely. `POSTHOG_ENABLED`, `POSTHOG_API_HOST`,
  `POSTHOG_PROJECT_ID`, `POSTHOG_PROJECT_API_KEY`, and `POSTHOG_PERSONAL_API_KEY` are no longer read
  and can be deleted from your `.env`; no replacement variable is needed and no other action is
  required.

- Operators can monitor agent-job phase latency and terminal outcomes through a documented JSON log and Prometheus contract.
- Workspace administrators now choose which practices their workspace reviews, instead of receiving a copy of the instance library at creation. Practice setup shows the library beside the practices you already have, so you can read a practice's full definition, the evidence it needs, and what it will look like in your workspace before you add it. Adding one gives you an independent copy you can edit; later library changes never rewrite it. A whole group can be added at once, and a group you removed earlier can be restored from the same place.

  Adding never starts sending feedback on its own. A practice Hephaestus can review starts at **Review before sending**, and a practice it cannot review stays **Off** until you connect what it reads.

  You can also add a whole group at once. Hephaestus shows every practice it would add, reuse, or skip first, and applies the result in one step or not at all. Adding is refused if the library or your workspace changed while you were reading the preview, so you always act on what you saw.

  Workspaces you already have keep everything in them, and a workspace that has never recorded a catalog installation still receives one at the next start, so nothing goes missing.

- Practice reviews can now be rolled out to part of a workspace instead of all of it. Choose which
  monitored repositories are reviewed and, for each of them, which base branches; choose whether
  everybody's work is reviewed or only selected people's. Before a change widens either list, a preview
  says how many repositories and people it would cover, so a pilot can be checked before it starts.
  Sending feedback is now its own switch: pause it and reviews keep running, developers can still read
  their own feedback in Hephaestus, and nothing reaches a pull request or the mentor. Feedback refused
  while paused is never released by resuming. Proposals that nobody has decided remain available for an
  administrator to approve or reject after sending resumes.

  When a review needs approval, the approval page now shows the exact summary and every inline comment
  as one package. One decision releases or rejects the whole review; automatically authorized observations
  in the same review wait for that decision instead of appearing early. After approval, the delivery
  page shows how many comments have reached the provider while safe retries finish the remainder.

  Every delivery decision now keeps its reasoning. On a piece of work under Review activity, a workspace
  administrator can see, for each attempt, which checks ran and in what order, which one stopped it, and
  the repository, branch, author and settings it was judged against — so "why did this go quiet?" is
  answerable from the screen instead of from the logs.

  **Operators:** reviews now run only on work whose author is a member of the workspace, so a pull request
  from an outside contributor who is not on the **Members** screen is no longer reviewed and no feedback is
  prepared about them. Signing in to Hephaestus does not make somebody a member. After upgrading, read the
  **People** count under Practices → Review → When and where; `MIGRATION.md` says how to cover anybody who
  is missing.

- Practice reviews deliver feedback again. A review measured a pull request, recorded what it found, and then stopped: the step that turns those observations into something a developer reads was never switched on, so every review ended with its results stored and nothing said. Reviews now compose feedback for each lane the occasion can reach — the note on the work, the developer's own practice pages, and an ongoing conversation — and issue reviews compose for the two longitudinal lanes, since an issue is not the work a note belongs on.

  **Operators:** feedback now appears where it previously did not, so a workspace with review switched on begins posting again. Nothing new is required of you, and the instance-wide Silent Mode brake still holds everything back while it is engaged — but if you upgraded during the window where reviews were silent, this is the change that ends it.

- **Operators:** Install, upgrade, and roll back with the signed release image lock; production and staging now refuse mutable tags or any image digest that did not pass the release evidence gate.
- Each piece of practice feedback now says what kind it is: a behaviour you demonstrated, a trap you avoided, something harmful that was done, or something needed that was left out. Reading a strength no longer means guessing whether you did the good thing or steered clear of the bad one — and the two kinds call for different responses.
- Hardens the reference deployment with HTTPS security headers, a TLS floor, a request-size ceiling, shared rate limits for costly operations, authenticated internal messaging, and container resource limits.

  **Operators:** Set the new required `NATS_USERNAME` and `NATS_PASSWORD` variables. Optional `*_CPUS` and `*_PIDS_LIMIT` variables tune container ceilings. Remote databases require TLS unless `HEPHAESTUS_DATABASE_ALLOW_INSECURE_REMOTE=true` explicitly accepts plaintext transport. Each server role's database pool now defaults to 20 connections instead of 30; the optional `HIKARI_MAXIMUM_POOL_SIZE` variable tunes it.

- Run sandboxed practice reviews and mentor sessions on Node.js 24 with a 256 MB JavaScript heap ceiling and scoped runner filesystem permissions.

  **Operators:** Upgrade the agent image and server together. Runtime contract v2 reports a mismatched image as unsupported; follow the coordinated upgrade steps in `MIGRATION.md`.

- Moves the container images to `ghcr.io/hephaestus-build/<image>` after the repository's transfer to the hephaestus-build organization, dropping the redundant `hephaestus/` path segment. Releases published before the move keep their images and signatures at `ghcr.io/ls1intum/hephaestus/<image>`; upgrades, deploys, and signature verification select the right namespace and signing identity per release automatically.

  **Operators:** From this release on, images pull from `ghcr.io/hephaestus-build/<image>`. Update any registry mirrors, egress allowlists, or hand-written image references (such as a pinned `HEPHAESTUS_AGENT_IMAGE_REFERENCE`); the standard install and upgrade flow needs no changes. Older releases remain valid at their original `ghcr.io/ls1intum/hephaestus/<image>` paths.

- A developer can open a practice group from their profile and see what its standing is actually built from: which practices contribute to the group, where each of them stands, and the feedback behind them. A standing is no longer a label you have to take on trust.
- A practice group with no verdict now says which kind of silence it is instead of one catch-all "No feedback yet": whether nothing in it has been reviewed for you yet, or whether it was reviewed and nothing could be judged — because the practices did not apply, or because the evidence did not settle the question. A developer can tell a review that ran and found nothing from one that never ran.

  An observation carries the same severity wording wherever it appears, and every severity is told apart by its own icon rather than by colour alone.

  The evidence behind an observation reads as a quoted passage with its source named. A quote from code shows the file and the line range, with numbered lines below, and is marked when it comes from the old side of the change — the line quoted is then not what the file says now. A quote from a conversation or a document shows the source and the passage without line numbers — those numbers are positions inside a stored copy, not places you could open, and printing them made a chat message look like a file. When a quote is withheld, the block says why: the secret scanner never stores text that looks like a credential, and the location is still named so you can read it at the source.

- A practice group now shows its review runs as complete moments: every observation from one review stays together, instead of being split across pages so that a review is only ever half-visible.

  Developers can answer the feedback they receive, not just rate it. Alongside marking a piece of feedback helpful or unhelpful, they can record what they did about it — addressed, disputed, or not applicable — and explain it in their own words. Disputing asks for that explanation, so a disagreement always arrives with a reason attached. Any part of an answer can be changed or withdrawn later.

- On their own profile, a developer now sees a compact summary per practice group: where they currently stand, the guidance behind that standing, and how the group has developed across recently reviewed work. These summaries appear on your own profile only — the standing is derived for the signed-in developer, so another person's profile does not show them.
- The application API can now answer where a developer stands in each practice group: the current standing and its guidance, how the group has developed across recently reviewed work, which kinds of work contributed feedback, a filterable observation history, and the complete review runs behind it. An undecided observation remains visible in that history without being presented as a verdict. Developers can also replace or delete their response to delivered feedback, recording whether it was helpful, how they handled it, and an optional explanation. Every endpoint answers only for the signed-in developer.

  **Operators:** direct API callers must replace `/practice-areas` with `/practice-groups`, use the corresponding group schema and field names, replace `/practices/learner` with `/practices/reviewed`, and move from the older reaction endpoint to the combined response endpoint. Existing response history is preserved; `MIGRATION.md` lists the contract changes. The generated Hephaestus web client is updated in the same release.

- Where you stand on a practice now follows your most recently reviewed work instead of the whole 90-day record. Two problem-free pieces of reviewed work in a row are enough for a practice to read as going well again, so fixing a habit becomes visible within two reviews — and a problem on your newest piece of reviewed work registers just as quickly. How much of the work went well is counted rather than merely whether anything went wrong, so a single problem among otherwise clean reviews no longer weighs the same as a run of them. The list of feedback below the standing is unchanged: it stays the complete record of what the window raised, while the standing above it describes where things stand now.
- The practice screens now read the way the decision is actually made, and they stop implying things that are not true.

  A practice leads with why the habit matters; what adding it will do sits at the bottom, next to the button that does it. **Not independently validated** is gone — it appeared on every practice, so it told you nothing while looking like a warning. In its place is a sentence saying nobody has measured how often the practice is right, which is why a new one starts by asking you to approve each piece of feedback.

  Provenance says what actually happens. A copy never tracks the catalog, whether you edited it or not, so the badges now say **Same as the catalog**, **Catalog changed, yours did not**, and **No longer in the catalog** — and the matching case is finally labelled instead of silent.

  Opening or dismissing a panel no longer moves the page behind it, panels slide rather than jump when you step back, and the whole thing respects a reduced-motion setting.

  Loading no longer means a spinner in an empty box: each screen draws the shape of what is coming, so nothing jumps when it arrives, and quick responses no longer flash a loading state at all.

  One word throughout: the set of practices this instance offers is the **catalog**.

- A practice group now reports how it has developed by comparing its four most recent relevant pieces of reviewed work with the four before them. It shows improvement or decline only when that evidence supports a direction; otherwise it reports that the direction is unclear or that more reviewed work is needed.
- Pull request previews are now self-service. Add the `preview` label to a pull request in this repository and it deploys; every commit after that redeploys on its own. A preview waits only for its images to be published, never for the test suite, so it exists even when the tests are red — and it runs the same artifacts staging and production run, so what you see is what ships. A comment on the pull request carries the preview link, and GitHub's native deployment link opens it too. Removing the label, closing the pull request, or converting it back to draft removes the stack. Up to three previews run at once by default, and when the host is full the pull request comment names the ones holding the slots.

  Each preview starts from a copy of staging's database, so workspaces and synced work are already there — and that copy is silenced before the app starts: review triggers, agent bindings and sweep schedules off, queued jobs cancelled, and the sign-in identity dropped so the preview issues its own tokens. It reads staging's event stream on a consumer of its own. Agent runs and inbound webhooks stay off. Previews never run for forks, nor for changes to the deployment workflows themselves. Stacked pull requests each get their own preview.

  **Operators:** follow the preview runbook before enabling the Coolify application. It requires a `preview` repository label, a preview-only Coolify application, two scoped Coolify secrets, and the repository variables listed there — including the optional `PREVIEW_MAX_ACTIVE` limit. Previews must be deployed onto the staging host: they seed from its database and read its event stream. That needs a read-only PostgreSQL role on staging, whose password goes in `PREVIEW_SEED_SOURCE_PASSWORD` — the runbook has the grant. Keep Coolify's automatic repository webhook disabled.

- **Operators:** PostgreSQL 18 is now the bundled and qualified database target. Before upgrading a stack whose volume was initialized by PostgreSQL 17, follow the documented dump-and-restore procedure; do not attach the old data directory to the new container.
- New and existing users now review a first-login transparency notice and make a separate, optional research choice before entering Hephaestus. Research participation is off by default, every grant and withdrawal is recorded with the exact notice version, and consent can be withdrawn in one action from settings.
- Production startup now reports all catalogued production configuration problems together without
  exposing configured values, and instance administrators can inspect redacted deployment and runtime
  readiness facts through the API. New self-hosted installations generate and preserve internal secrets
  with `setup.sh`. **Operators:** validate production settings against the configuration readiness guide
  before upgrading; the process now refuses to start when a catalogued required setting is missing or
  invalid.
- Removing a practice group now asks what should happen to the practices in it: keep them and move them to Unassigned, or delete them together with the group. Deleting them also deletes their observations, and the dialog says so before you choose. Previously the practices were always kept, with no way to remove a group and its practices in one step.
- Operators can rotate stored integration credential encryption keys without disconnecting configured providers. **Operators:** set `HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY` before upgrading; the supported self-host installer derives the initial value automatically. The optional `HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY_VERSION`, `HEPHAESTUS_SECURITY_PRIOR_CREDENTIAL_ENCRYPTION_KEY`, `HEPHAESTUS_SECURITY_PRIOR_CREDENTIAL_ENCRYPTION_KEY_VERSION`, and `HEPHAESTUS_SECURITY_CREDENTIAL_ROTATION_ENABLED` variables drive the documented online rotation procedure.
- **Operators:** the PostgreSQL Compose volume keeps its stable `postgresql-data` name across the 17 → 18 upgrade instead of moving to a version-suffixed `postgresql-data-v18`. This corrects the PostgreSQL 18 qualification shipping in this same release, so no deployed instance ever sees the `-v18` name. The upgrade is dump, remove the volume, restore into the freshly initialized PostgreSQL 18 cluster; a PostgreSQL 18 container started against un-migrated PostgreSQL 17 data refuses to start instead of coming up empty.
- Operators can now ingest application logs as structured JSON, correlate agent-job logs by job or workspace, and scrape application metrics from the Prometheus actuator endpoint. Bearer, GitLab, GitHub, and token-query-string credentials are masked before console output.

  **Operators:** the server now writes one JSON object per log line instead of plain text, by default and in every profile. Anything that parses the previous plain-text format — log shippers, alerts, grep-based tooling — must be updated to read JSON; see `MIGRATION.md`.

- HTTP responses now expose a request ID that follows queued reviews through sandbox and model calls, so operators can correlate request, job, proxy, sandbox, and Sentry records without a tracing collector.

### Patch Changes

- A review comment now stays as it was written. Where a later look at the same change used to rewrite the original comment in place — and quietly demote anything already answered on the diff — it now leaves a new comment beside the old one, the way a person would. The comment also stops repeating the notes that sit on the diff: those live on the lines they are about, and anything that could not be placed on a line falls back into the comment rather than disappearing between the two.
- Keyboard users can skip repeated navigation and move directly to the page's main content. The documentation now explains the current accessibility assessment and how to report barriers.
- LLM usage reports and budget enforcement now record and price prompt-cache writes separately from ordinary input tokens.
- Practice setup no longer sends you to another page to look at something on it. Selecting a practice — one of yours, or one the library is offering — opens it beside the tree you were reading, and selecting something inside that opens on top of it, so you can go two levels deep and step back one at a time with Escape, a press on the page, the browser's Back button, or a swipe. The page behind stays readable rather than blurred, and each panel leaves a column of the one beneath it showing.

  Your own practices now have a read-only view for the first time. Opening one used to mean opening the edit form, so "what does this practice say?" and "change this practice" were the same act; now reading is reading, and editing is one clearly marked step away. A practice looks the same whether you met it in the library or in your own tree, because both show the same definition.

  Writing a practice no longer takes over the page either — on Practice setup and in the instance catalog, **Create** and **Edit** open beside the tree the practice belongs to, so you can see where it is going while you write it. An editor closes the same four ways everything else does — Escape, a press on the page beside it, a swipe, or its own controls — and asks before discarding unsaved changes on any of them, so nothing is lost and nothing silently refuses to close. The old addresses still work and open the same editor.

  Adding a practice returns you to the library you were working through — the practice moves into your own tree and stops being offered — instead of dropping you into an edit form. Adding five practices is now five selections rather than five round trips. Everything is addressable: the URL you are looking at is the URL you can share, and it reopens exactly the panels you had open.

- A comment written alongside "not helpful" is no longer lost. Explaining why a piece of feedback missed the mark, without also saying whether you addressed or disputed it, stored the text and then never showed it again — the next answer overwrote the reading with its own empty comment. The words now stay with the answer they came with.
- Creating or editing a practice group now lets you pick its icon and colour, the same way the instance library does. Left alone, both still follow the group's name.

  A practice's "What to look for" is written in markdown — the editor says so — and the read view now renders it. Headings, lists, emphasis and inline code used to reach you as literal `##` and `-` characters in one long paragraph of bold text.

- Releases now reject high and critical image vulnerabilities unless a disposition is bound to the exact image digest and platform, owned, evidence-backed, and expires within 90 days. Clean verification and recurring rescans authenticate and re-evaluate the same signed release lock.
- Pull request responses no longer require a URL when the upstream provider does not supply one.
- Makes the agent and PostgreSQL images reproducible by installing the agent SDK from a committed lockfile and pinning every supported PostgreSQL base image by digest.
- The landing and about pages now say plainly what Hephaestus is, show the kind of gap it points out, name the practice groups a workspace can turn on, and credit Applied Education Technologies at TUM.
- Hardens automated reviews and mentor conversations against instructions embedded in imported work, messages, and documents.
- No operator action is required for the repository's package-manager migration.
- Practice-review comments now identify themselves as AI-generated and link to an explanation and delivery controls.
- Review runs now identify every eligible practice they did not evaluate, so partial reviews no longer appear complete.
- Updates the frameworks the web application is built from. Error reports still infer nothing about
  who reported them, and now say category by category what they may carry. No action is needed to
  upgrade.
- The documentation now lives at <https://docs.hephaestus.build>. Links in the web app, the sample configuration files, and server messages point at the new address, and the old github.io pages redirect there — no action needed.
- Fixes three faults in the sliding panels used across practice setup and the instance catalog. A panel now slides in from the edge instead of appearing fully formed. Opening a panel on top of another no longer makes the one behind jump back and re-animate when you step back out of it. And a covered panel keeps a readable column of its own content on screen rather than a bare strip of its margin, which is the whole reason these stack instead of replacing each other.
- A review whose evidence check fails on one observation now delivers the others. The check that refuses to show a developer a claim it cannot trace back to the code applied to the whole review at once: one practice that mis-quoted its source — by a stray character, in a file the reader never sees — withheld every other observation in that review, including correct, fully evidenced ones. The developer saw nothing at all. Only a quote that does not match its source is treated this way; a citation to evidence the review never gathered still stops the whole delivery, as before. What was withheld is logged with the reason, and a review in which no claim can be verified still fails rather than arriving empty.
- Practice reviews now reuse shared evidence while assessing every applicable practice, recover missing coverage, and produce one coherent set of feedback.
- In-context practice feedback now uses the default delivery preference for developers who have not saved
  account settings. Explicit opt-outs remain honoured everywhere.
- Feedback about a practice no longer disappears when a later review of the same work never got to that practice. A review that was skipped for partial evidence, refused, timed out or ran out of budget covers fewer practices than the one before it, and the untouched practices' earlier observations were being dropped as though the newer review had reconsidered them — so an interrupted review looked exactly like a fixed habit. A later review now replaces only what it actually re-examined. The same holds per person: a review that had something to say about one contributor no longer clears what an earlier one found about another. Re-reviewing the same work with the same practice still replaces the earlier verdict, as before.
- On preview and staging deployments the footer's branch link now opens the branch it names. Builds of
  a pull request recorded the merge ref (`1538/merge`) rather than the branch, so the link led nowhere.
- The webapp image is now built from a digest-pinned nginx base without an ad-hoc package-upgrade layer, so the image you deploy matches its published SBOM and signed provenance; base updates arrive as reviewed dependency bumps instead of changing silently at build time.
- Hephaestus container images now install the operating-system security updates published since their
  base image was built, instead of shipping whatever the base image happened to contain. The web
  application image carries no known high or critical operating-system vulnerabilities as of this
  release. No action is needed to upgrade.
- New agent bindings default to a three-hour run timeout, allowing comprehensive reviews to finish when model requests are queued.
- Notes prepared for the mentor now say where a point has already been put to the developer and whether anything has moved without help, so a conversation does not repeat feedback they have already had twice. Notes written before this carry no such record, which reads as nothing having been said rather than as nothing to say.
- When the library changes while you are reading a group's plan, the panel now stays open and shows you the refreshed plan, the same way a single practice already did. It used to close and leave you a message asking you to go and look at the group again.
- Screen readers now announce what every dropdown list is for. The status, timeframe, work-type,
  rows-per-page and model pickers each opened a list of options with no name attached, so the list
  itself was announced as unlabelled.

  Also fixed, all surfaced by a stricter type and lint gate across the whole codebase:

  - A review schedule saved with a time that had no minutes (`9` rather than `09:00`) stored no minute
    at all instead of falling back to the hour's start.
  - Audit-log entries and the instance catalog version panel printed `[object Object]` for any field
    whose value was not plain text.
  - A cookie-consent choice was read back from browser storage without checking it, so a corrupted
    entry could be treated as a decision.
  - A theme, a workspace role or a feature flag that the browser or server reported as something this
    build does not recognise is now ignored rather than trusted: the theme falls back to the default,
    the role is refused, and the flag reads as off.
  - GitLab sub-issue sync could delete parent links it had never looked at. When a page walk stopped
    early — an error, or a repository past the pagination ceiling — the cleanup step still ran against
    the partial result and cleared the parent of every issue whose link lived on a page it never
    fetched, then reported the sync as completed.
  - Server errors now keep their original stack trace. Fifty-two places caught an exception and threw a
    new one without attaching the cause, so the log recorded where the failure was reported rather than
    where it happened. Sign-in, token validation and Slack preference failures were all affected.
  - Scrollbars inside scrollable panels rendered 2px wide with no border instead of the intended 10px.
  - A checkbox or radio that is switched off now looks switched off: its label kept full contrast, and
    the control itself showed neither the dimming nor the blocked cursor.
  - The primary button gave no hover feedback. The style was written so that it only applied when the
    button was rendered as a link, so the most-used button in the app looked inert under the cursor.
  - A mentor attachment that failed to upload disappeared with no message, leaving the sender believing
    it was attached. The failure is now reported.
  - A disabled accordion section still opened when clicked.
  - Copying a mentor reply to the clipboard failed silently when the browser refused.
  - Countdowns now advance while the page is open: an Outline token's expiry, and the wait shown while a
    sync is rate-limited, previously only moved when something else on the page happened to redraw.
  - Screen readers no longer hear an orientation announced on grouped toggle buttons, which is not
    something a group can meaningfully have.
  - The achievements API described an unlock time as always present, even for an achievement nobody
    has earned. It is now reported as absent, which is what the server was already sending.

- A panel covered by another one now leaves noticeably more of itself showing, so the thing you opened from stays readable rather than reduced to a stripe of its margin.
- The server image no longer ships a cryptography library with a known critical vulnerability, so it passes a high- and critical-severity image scan with nothing left to disposition. Deployments that talk to a TLS-protected Docker daemon keep working unchanged.
- Clears 22 high and critical vulnerabilities from the PostgreSQL image. The image no longer carries the bundled Go helper that dropped privileges at start-up — the same step now uses a tool the operating-system updates keep patched, so the vulnerabilities cannot come back with the next rebuild. The database initialises, restarts and runs exactly as before, and no configuration changes.
- Tidies the practice and group editors. Their Save and Cancel buttons now sit on the panel's own bottom edge, spanning it, instead of floating in a bar that stopped short of both sides and left a strip of empty space beneath it. The fields fill the panel rather than stopping partway across, so the buttons line up with them. Panel headings no longer squeeze the practice name into a narrow column beside a badge — the badge moves under the name, which leaves the name room to read on a phone. The scrollable part of a panel can also be scrolled from the keyboard, including while a form is saving and every field in it is disabled.
- Editing a practice no longer costs you your place: opening the editor from a practice panel and saving or cancelling returns you to that panel, with the catalog still open where you left it.

  Rows that pair a label with a dropdown now stack on a narrow screen instead of squeezing the label into a sliver beside it.

- Disputing feedback now waits for the required explanation before saving the response, and selected practices and expanded observations remain available when a practice-group page is refreshed or shared.
- The practice screens say one thing one way. The set of practices an instance offers is the **catalog** everywhere, entries are **included** or **excluded** rather than offered, a practice with no group is **Unassigned**, and the grouping is called a **group** — or not named at all where its own name is already on screen.

  Filtering the practice list to nothing now says so and gives you a button to clear the filter, instead of leaving you with empty groups and a note about a filter you had no way to remove.

- Browser errors now carry release and source-map context and show recovery controls. Server and browser reports omit Sentry request, user, and breadcrumb context.
- Updates Spring Boot to 4.0.7 for CVE-2026-40992 and the PostgreSQL driver to 42.7.12 for CVE-2026-54291.
- Prevents observations from crossing workspace boundaries and preserves the practice revision that produced each observation.
- Ensures practice reviews and mentor conversations use the configured model, and prevents mentor responses from completing while automatic retries are still running.
- Review comments no longer repeat their own issue count in the opening line, no longer run a strength and its next step together into one unpunctuated sentence, and no longer report how long the run took.
- Practice reviews now assess reviewer-facing practices against the person who submitted each review, including when several reviews target the same pull request revision.
- A problem the review found by opening a file now arrives as a comment on the changed line, rather than as a paragraph at the bottom of the merge request.
- A review comment now leads with its most serious point and the one edit that fixes it, instead of leading with whichever one happened to have no line number attached. Each point says what to do before it says why it matters, and the reasoning is one sentence rather than the same paragraph on every review that touches the practice.
- A review comment now opens with a sentence written about your change, instead of one of a handful of fixed lines that read the same on every review — including on reviews that opened with praise ahead of a serious problem. When the review has nothing worth opening on, it opens on its first observation.
- Review comments no longer append the workspace's own wording about a practice to each note. That paragraph was identical on every review that touched the practice, and it was about the practice rather than about the change in front of you. The practice still decides what gets raised; it just doesn't get quoted back.
- Workspace administrators now confirm before setting practices, groups, or the workspace default to Send automatically. Feedback already awaiting approval remains unchanged.
- Prevents workspace profiles and activity views from revealing users who only belong to another workspace.
- OAuth return targets now reject excessive percent-encoding, and OAuth intent cookies enforce expiration and future timestamps at millisecond precision.
- Releases now publish verifiable SBOM, license, provenance, signature, and vulnerability evidence for every supported production image and platform. Production NATS, Traefik, nginx, and Alpine images are pinned to reviewed digests and covered by the same release evidence and recurring scans as Hephaestus images.
- Workspace isolation checks now fail closed by default instead of allowing a detected unscoped query to continue.
- Hephaestus now uses the signal-blue Heph mark across the web app, documentation, README, browser and installable-app icons, and link previews.
- The sortable columns in the workspace members and achievements admin tables now say which column is
  sorted and in which direction — the arrow points, and a screen reader announces it. Both showed the
  same static icon whatever the sort was. Their "Columns" menus no longer offer the column of row
  actions, which was never meaningful to hide, and while a search is active both tables now count
  "Showing 5 of 12" against the rows that matched rather than against every row.
- Rejects mentor chat requests missing a message and integration connection requests missing a provider kind.
- A start that cannot read one of its settings — a variable referenced but never provided, or one that
  refers to itself — now prints the configuration report naming that setting, instead of ending at a
  stack trace about an unresolved placeholder. A setting that cannot be read is never answered with its
  default either, so a security switch whose value is unreadable is reported as needing attention
  rather than as satisfied, and the reason is logged.
- Agent sandboxes now use short-lived, proxy-scoped JWTs instead of reusable database-backed job secrets.
- Fixes the "Uses Hephaestus default" notice in the instance practice catalog running edge to edge while every field below it was indented. It now sits inside the panel like the rest of the content, and scrolls with it instead of holding a fixed strip at the top.
- Practice reviews now also start for practices that have no precompute script. Preparing the sandbox failed for those, so the review ended before it began.

## 0.74.0

### Minor Changes

- A run that is waiting on a spend cap now says so. Jobs held because their monthly LLM cap is
  exhausted used to be indistinguishable from jobs waiting for a free worker, both in the API and on
  the queue metrics — a capped workspace read as a queue of depth zero, exactly like an idle one. Each
  job now reports when it becomes eligible to run and, when an admin can release it, why it is waiting;
  and a new `agent.queue.held` metric counts the jobs parked on a cap, so a paused instance can be
  alerted on instead of looking healthy. Raising the cap still releases them by itself.

  Practices → **Runs** shows it too. A held run reads "Held · Over the AI budget · due in …" beneath
  its status, and a run backing off after a crash says when it will be tried again; every other run
  looks exactly as it did, because it is claimable right now and has nothing to wait for. Opening a
  held run adds an **On hold** note: the run is parked rather than failed, it resumes on its own once
  the cap is raised or the month rolls over, and AI usage names which purse is capped.

- Eight defect-focused code practices can now record a clean, fully searched change as a strength instead of treating it like irrelevant work. This covers error handling, input validation, unsafe crashes, untrusted input, insecure defaults, duplication, oversized functions, and leftover debug code.

  A clean result is allowed only when the practice declares an exhaustive source and the observation records the bounded corpus it searched. For code review, that claim covers the added and changed lines—not unchanged code, callers, runtime behavior, or overall correctness. If the available evidence cannot support that bounded claim, the review reports insufficient evidence rather than an unearned all-clear.

- The practice editor now asks when a practice is reviewed, and what each of those reviews reads —
  separately, for each occasion. A practice used to have one flat list of moments that started a review
  and one shared set of evidence behind all of them, so the only requirements it could state were the
  ones true of every moment at once. It can now say, for example: review this when the work arrives, and
  review it again at the merge — where that second review additionally reads the review threads in full.

  That second answer is what makes an honest statement about something _missing_ possible. A source can
  now be marked "this review says what is missing from it", which refuses the review outright on a
  partial capture rather than letting an incomplete list read as "there was nothing there". The editor
  offers it only on sources that can actually be captured whole, so the claim can never rest on a source
  that could never support it.

  The kind of work a practice reviews is no longer a separate field that could disagree with its
  moments; it is read off them. Existing practices are unchanged: each keeps its moments as a single
  occasion with the evidence it already had.

- A review comment now tells a developer what the review saw, and stops there. Every practice used to
  end on a next step written at the moment of measuring — and where the review had already decided
  what to do about a practice, that step is still there, written by the stage that can see the person's
  whole history. Where it had not, the comment now ends on the observation and the practice's "why this
  matters" instead of on advice invented to fill the slot.

  The change is there to make the measurements themselves more honest. Asking one step to record what
  it saw _and_ prescribe a remedy pulls it toward finding a fault worth prescribing against, and the
  three answers that assert nothing is wrong — a strength, a practice with nothing here to judge, and a
  question the evidence could not settle — are the ones that were being lost to it.

  Two comments that could previously land badly no longer can: a note whose text was entirely internal
  grading vocabulary is not placed on the diff at all (it appears in the summary instead, so nothing is
  lost), and a long comment is now cut on a sentence rather than mid-word, closing any code block the
  cut would have left open.

- A review that reads the repository around a change now says how much of it it actually read. Very large repositories are read up to a ceiling — 20,000 files and 32 MiB by default, skipping any single file over 10 MiB — and when a ceiling is reached the repository evidence is marked incomplete and names what was left out. Practices that judge work by something being absent from the repository are skipped on an incomplete read instead of answering from the part that was read, so "this does not exist anywhere in the repository" is only ever said about a repository that was read in full. Reviews of ordinary repositories are unaffected; very large ones cost less and no longer risk an unbounded bill.

  The ceilings are optional and default to the values above; set `GIT_TREE_MAX_FILES`, `GIT_TREE_MAX_TOTAL_SIZE` or `GIT_TREE_MAX_FILE_SIZE` to raise or lower them.

- Reviews no longer report something as missing unless they can say where they looked for it. An observation that claims a practice is absent now has to record the sources it searched, what it searched for, and what the search did not cover — and it is rejected if it skipped a source the practice is supposed to search before concluding an absence. Expect slightly fewer "this is missing" observations, and more of them saying "could not be determined" instead: those are the ones that were previously being asserted from a partial view of the evidence.
- The two admin consoles now call the same thing by the same name. Both the instance console and a
  workspace's own console have an **AI models**, an **AI usage** and an **Audit log** page, and the
  sidebar tells you which console you are in. In a workspace, "Manage members" / "Manage teams" /
  "Manage achievements" / "Manage workspace" are now just **Members**, **Teams**, **Achievements** and
  **Settings**, and "Usage" is **AI usage**. Every admin page also sets a browser tab title, so an
  instance tab and a workspace tab are finally distinguishable when both are open.

  The instance console's new model catalogue sits at `/admin/models`, the same address the workspace
  page has always used.

- Setting up AI for a workspace is now one page. Under Administration → "AI models", a workspace
  administrator picks the model that runs practice reviews and the model that runs the mentor
  directly — one card each, with an active toggle, a readiness indicator, and optional advanced
  limits (timeout, concurrent runs, internet access). This replaces the previous flow of creating named configurations and wiring them up on separate pages.

  Practice review now runs exactly the model you assign to it. Previously, a workspace with no
  explicit assignment fanned out to every enabled configuration, submitting one review per
  configuration for the same event — multiplying both cost and duplicate feedback. A workspace with no
  practice-reviews model assigned now runs no reviews until one is assigned.

  Budget enforcement is more accurate and more honest:
  - When a workspace crosses its monthly cap, review work that was already queued is now **held and
    resumes automatically** once the cap is raised or the month rolls over, instead of being dropped
    the moment the cap is crossed. A held job is kept for up to seven days from when it was queued; a
    job still over cap after that is cancelled rather than held indefinitely. Raising the cap is the only
    way to release a held job inside that window — the month rolls over too late for anything queued
    before the 24th.
  - Once a workspace is over its cap, the in-app AI proxy refuses new calls, so a run already in
    progress can no longer keep spending unbounded.
  - A run that crashes or times out mid-way now records the calls it actually made, instead of
    reporting zero — so the cap can see spend that used to leak.

  **Operators:** two changes may need action. (1) The instance-wide "usage without a known price"
  Warn/Block setting has been removed; a workspace that has a cap set and unverifiable spend is now
  always paused (a cap you cannot verify is not a cap), while an uncapped workspace is never paused —
  no configuration is needed. (2) Practice review no longer runs on every configuration by default,
  so a workspace that relied on that implicit behaviour needs a practice-reviews model assigned
  before its reviews resume. This is part of the one post-upgrade pass over each workspace's AI models
  page that `MIGRATION.md` describes — do it once, there, rather than as a separate step.

- Practice reviews and mentor conversations now run in the agent sandbox image built from the same
  commit as the application server. A deployment that tracked `main` previously fell back to the newest
  released sandbox image, which pairs a server with a sandbox nobody built it against — reviews and
  mentor turns then failed inside the container with nothing explaining why. The server now reports at
  startup when the sandbox image cannot run it, naming both versions.

  **Operators:** the sandbox image now follows `IMAGE_TAG`, so a tag that moves between builds refuses
  to start — `IMAGE_TAG=latest`, which earlier example configuration shipped, and equally a partial
  version such as `0.73`, which every patch release moves. The same goes for setting
  `HEPHAESTUS_AGENT_IMAGE_REFERENCE` to one. Set `IMAGE_TAG` to a full release version or a commit SHA,
  and remove or digest-pin the reference override, before upgrading. This applies even with the agent
  disabled. Release deployments that changed neither, and take the signed digest pin, are unaffected.
  See MIGRATION.md.

- Practice-review job execution no longer needs NATS — the agent job queue now runs on
  PostgreSQL. Smallest self-host deployments that only want practice review can drop a moving part.
  The queue now also prunes its own history automatically, so a busy instance no longer accumulates
  finished jobs without bound, and it reports its depth and the age of its oldest waiting job as
  metrics rather than leaving you to infer them from logs.

  **Operators:** replace `AGENT_NATS_ENABLED` with `AGENT_ENABLED` (and drop
  `HEPHAESTUS_AGENT_NATS_SERVER`, `AGENT_NATS_MAX_ACK_PENDING`, `AGENT_NATS_FETCH_BATCH_SIZE`) on
  every role that submits, executes, or recovers jobs; optional new tuning is `AGENT_POLL_INTERVAL`,
  `AGENT_CLAIM_BATCH_SIZE`, `AGENT_MAX_RETRIES`, `AGENT_PAYLOAD_RETENTION` (default `P14D`), and
  `AGENT_ROW_RETENTION` (default `P90D`). NATS is still required for webhook and sync ingest.

- A workspace's per-run timeout under Administration → AI models is now capped at one hour (it already
  had a 30-second floor). A single agent run has an upper bound again, and the sweep that closes and
  bills runs abandoned by a crashed worker is sized from it — previously an unusually long timeout could
  let that sweep close a mentor conversation that was still answering. The form catches a longer value
  as you type it, with the reason beside the field, instead of sending it and reporting a rejection
  that named neither the number nor the limit.

  **Operators:** check any workspace whose timeout was set above one hour. Existing settings are kept as
  they are, so such a workspace goes on running to its stored value and cannot save any other change on
  that page until the timeout is lowered. See `MIGRATION.md`.

- Practice reviews can now actually start. The application server and worker run unprivileged, so every attempt to launch an agent sandbox was refused by the Docker socket with a permission error and no review ever ran. They now join the host's Docker group.

  **Operators:** set `DOCKER_GROUP_ID` to the group id that owns `/var/run/docker.sock` on your host — `getent group docker | cut -d: -f3` prints it. There is no portable default, so a deployment that leaves it unset keeps failing the same way it does today.

- An instance no longer publishes its API documentation to the internet. Previously both the full
  OpenAPI description and the interactive Swagger UI answered any unauthenticated request, so anyone
  who knew the address could read the complete list of routes — including the instance-admin and
  workspace-admin ones — and use the built-in "try it out" form against them. The routes themselves
  always required a login, but the map of them no longer needs to be public.

  This now holds for every way the server is run, not only production: a staging or evaluation instance
  reachable from the internet published the same list.

  Nothing is required of you at upgrade. If you deliberately published the API description — for a
  client generator or an internal integration — set `SPRINGDOC_API_DOCS_ENABLED=true`, and
  `SPRINGDOC_SWAGGER_UI_ENABLED=true` for the browser UI, to keep it reachable.

- Adds a "Review this now" button to a piece of work's review activity page, so you can ask for a review instead of waiting for one. Only the work's author or assignees, or a workspace admin, can ask — a review's feedback goes to the author, not to whoever asked for it. When no review starts, the page says why in the same words the rest of the product uses, rather than reporting an error.

  Asking is rate limited twice: a second ask about the same piece of work inside the workspace's review cooldown is turned down, and one person can ask for at most 5 reviews an hour in a workspace. Both limits are configurable and the defaults need no change.

- Adding, editing or removing a login provider is now recorded on the instance audit trail. Until now
  these three actions — the ones that decide how everybody signs in to the instance — left no entry at
  all, so an unexpected change to a sign-in method could not be traced back to who made it. Each entry
  names the provider, whether it ended up enabled, and which fields a change touched; a rotated client
  secret is listed as having changed, but its value is never stored. Instance administrators find the
  entries alongside role changes and impersonation under Administration → Audit log.
- You can now self-host Hephaestus on a single Linux server. One supported Docker Compose stack —
  application server, webhook receiver, PostgreSQL and NATS behind a TLS reverse proxy — reuses the
  maintainers' own service definitions, so there is no second copy to fall out of date. Follow the new
  [install guide](https://ls1intum.github.io/Hephaestus/admin/install); GitHub App setup, manual
  webhook creation, and backup/restore each have a companion page.

  Existing deployments are unaffected: the reference Compose files are unchanged apart from making the
  NATS JetStream limits overridable, with the defaults unchanged.

- Workspace teams can review proposed practice feedback before sending it and promote reliable practices to automatic delivery.
- Administrators can now see a history of changes to a workspace's AI-settings controls — who changed a
  setting, when, and from what to what. It covers the practice-review policy, which model is bound to
  practice reviews and to the mentor, and the run limits on those bindings. Each entry shows
  the field-level before/after, keeps the author — including changes made while impersonating another
  user — and never stores credentials such as API keys. A workspace administrator finds it under
  Administration → "Audit log" for their own workspace; an instance administrator gets a
  cross-workspace view under the instance-admin console. The history is append-only and retained for
  twelve months.
- The core NATS port can now be exposed beyond localhost. It stays bound to `127.0.0.1` by default;
  set `NATS_BIND_HOST=0.0.0.0` (or a specific interface address) to let other hosts reach the bus — for
  example when a separate environment consumes events from this one's JetStream.

  Expose it only on a trusted or firewalled network: the bus is unauthenticated, so a public bind puts
  its contents within reach of anyone who can route to the host.

- Instance administrators can manage the starting practice catalog for new workspaces under **Admin →
  Practice catalog**. Areas and practices can be created, customized, included, excluded, and arranged
  by dragging, by keyboard, or through the row menu; no numeric positions need to be managed. Concurrent
  edits are rejected rather than overwritten. A custom arrangement can be reset to the order included
  with Hephaestus at any time.

  New workspaces receive the entries included by the instance, including entries created there. Existing
  workspaces never change automatically. Hephaestus defaults update automatically until an instance
  administrator customizes them. A customized entry keeps its saved definition when a new default arrives;
  the catalog shows whether applying the update would change review behavior, wording or guidance, or area
  appearance, and lets the administrator inspect the incoming definition before applying it or keeping
  the saved version. Excluding an area also excludes its included practices from new workspaces, and the
  confirmation names them before the change.

- Practice review screens now say where a piece of feedback went and what became of it as two separate answers, instead of showing whichever one happened to be set. A feedback detail shows the delivery as a trace: when it was composed, what held it back if anything did, and where it ended up.

  Feedback the mentor has since raised in a chat now reads "Delivered in conversation", so feedback that has landed is no longer listed the same way as feedback still waiting for that chat.

  The fourteen reasons feedback can be withheld are grouped into four you can filter by — the work moved on, policy kept it quiet, the developer's choice, and housekeeping — while each row still shows its own precise reason. Severity, practice status, place and reason are all on the filter bar; nothing hides behind "More filters" any more. Every filter option carries the same colour and icon as the tag it filters for.

- Workspace admins can now inspect each review from **Practices → Practice reviews**, including its
  observations and feedback—even when delivery was withheld or failed.
- Written documents are now a kind of work a practice can be about, and practices about them run.
  Publishing, editing or archiving a page in a connected Outline wiki is recorded against that page and
  starts a review of it, the practice editor lists documents as a kind of work to review alongside pull
  requests, issues and conversations, and a bundled practice asks whether a published decision record says what else the
  team considered and why those options lost — so decision records get read for the first time.

  A document review reads only the document: its title, collection, authorship and body. The results
  land on the author's own profile, and nothing is written back into the wiki.

  Practices bound to a document are recorded and shown as waiting until an Outline connection exists,
  the same way a practice bound to a merge request waits for an SCM connection. Where a review does not
  start, the reason is recorded rather than lost — the document's author has not linked their account,
  every bound practice is turned off, the workspace's budget is spent — and the ones an administrator
  can lift are retried automatically once they do.

  A document is reviewed when the wiki tells Hephaestus it changed. The periodic sync that catches up
  on changes missed while that connection was down refreshes the mirrored copy without starting reviews
  for them.

- A practice now decides for itself whether a draft is worth reviewing. Previously a single workspace
  switch, "Skip drafts", silenced every practice on every draft — including the one whose whole subject
  is how work is handed over, so its advice about draft hand-offs could never actually reach a draft.
  The switch and its instance-wide default are gone; each practice's occasion says whether it includes
  drafts. In the shipped catalogue, only "Ready and traceable handoff" opts in.

  **Operators:** remove `PRACTICE_REVIEW_SKIP_DRAFTS` from your environment — it is no longer read. If
  you had drafts switched off, expect that one practice to start commenting on draft pull requests; no
  other practice reviews a draft.

- The practice editor now shows how a practice's evidence requirements have actually turned out: how many of the recent reviews they let through, and which source skipped the rest. Requirements that quietly skip most reviews used to look identical to ones that never skip.

  Two sources stop overstating what they hold. Linked work items and Outline documents are both found by heuristics that cannot establish they found everything, so neither is reported as fully captured any more, and a practice can no longer require that of them.

  The manifest recorded with each review states only what the capture itself establishes. Where a source's completeness and fidelity are fixed by its contract, the manifest pins that contract by digest rather than restating it, so the two can no longer disagree.

- Refuses to start when the retention window for cached review evidence is set below one day. Zero was
  accepted and read as the opposite of what it looks like: rather than switching the cleanup off, it
  made every cached job directory eligible for deletion on the next sweep.

  **Operators:** the shipped default of 30 days needs no change. If you set
  `HEPHAESTUS_FABRIC_GC_RETENTION_DAYS`, it must now be `1` or more; `0` or a negative value stops the
  server starting, with the limit in the message. There is no value that switches the cleanup off — set
  a long window instead.

- The directory Hephaestus keeps its working copies in is now named by `HEPHAESTUS_FABRIC_ROOT`. It has
  held more than repository clones for several releases — cached review evidence and per-job manifests
  sit beside them — and it is now named for what it is rather than for the one thing it started as.

  **Operators:** if you set `GIT_STORAGE_PATH`, set `HEPHAESTUS_FABRIC_ROOT` to the same value before
  starting the new version, then remove the old one. `GIT_STORAGE_PATH` is no longer read and there is
  no alias, so an instance that keeps it does not fail — it silently falls back to `/data/git-repos`
  and writes everything to a directory you did not choose. Deployments that use the shipped Compose
  files unchanged are unaffected; those files already pinned this path and now pass the new name for
  the same directory. See `MIGRATION.md`.

- Hephaestus now produces a third kind of feedback: written for one developer, private to them, and
  about what keeps happening across several pieces of their work rather than what is wrong in one.
  Where a note on a pull request says what to change before merging, this says the habit behind the
  notes, the pieces of work it showed up on, and one thing to try on the next change. It is not the
  pull-request comments reorganised — it is composed separately, by its own step, after a review has
  finished measuring, and it exists precisely to say the thing a comment on one change can never say.

  **This release has no page of its own for it.** The feedback is composed, stored and available
  through the API, and it is what a developer's practice pages will read; it is not reachable as a
  standalone surface yet.

  A message is only composed once the same problem has shown up on at least two separate pieces of
  work, at most two habits are offered at a time, and the same habit stays quiet for two weeks after it
  was raised. Feedback that judges the person rather than the work is refused here as it is in the
  mentor chat.

  **It is private.** Workspace admins and instructors can still see on the review surfaces that a
  message was prepared, whether it was delivered, and why one was withheld — they cannot read what it
  said. That is deliberate and it is the direction that can be revisited later; the reverse cannot.

  Feedback from a retrospective backfill campaign is not composed here. A backfill is a snapshot of
  finished work, and this feedback makes claims about what keeps happening, so a sweep over a year of
  history will not arrive as a wall of advice on the day you run it.

  Reviews of documentation pages continue to record what they find without delivering anything; turning
  that on is a separate, deliberate step.

  Practices that judge how somebody _reviews_ a teammate's change — leaving specific comments, asking
  rather than demanding, reading before approving — now say so, and a review that cannot name the
  reviewer does not run rather than recording the observation against the author of the change, which
  is what happened before. **Operators:** an occasion records who it judges, and a workspace set up
  before this release still holds the old wording for those three practices until they are updated from
  the catalogue on the practice-catalogue screen; until then they keep behaving as they did. Every other
  practice is unaffected.

- Feedback for all three surfaces is now written in one deliberate step after the review has finished
  measuring, instead of each surface deciding on its own. That step sees what the review just found,
  what earlier reviews recorded about the same person, what has already been said to them, what is
  still waiting to be read, and how each recurring problem moved — so it can say "this is the third
  time", stay quiet about something that has not changed, or point out that last review's gap is
  closed.

  Each surface now gets what it is for. A note on the merge request is about this change and the one
  edit to make before merging. The feedback written for you alone is about what keeps happening across
  several pieces of your work and one habit to try next time, and it never re-quotes a line of code. A mentor
  conversation opens with a question so you reach the diagnosis yourself, and holds the evidence back
  until you have answered — the mentor still writes the words of the turn, so nothing goes stale
  waiting to be raised.

  A note on the merge request can only be placed on a line the change actually touches: the composition
  step names an observation and one of its own recorded citations, and the server resolves the file and
  line from that, so a note can no longer land somewhere the diff does not contain.

  Fixes advice on an observation's detail page being read from another workspace's feedback when the
  same observation was referenced from both.

- Fixes self-hosted GitLab instances being pointed at someone else's GitLab. The setting for which
  GitLab workspace creation and repository sync talk to is documented to follow your GitLab login URL
  when you do not set it, but the shipped compose file pinned it to a specific university's server, so
  that fallback never happened: an operator who configured only their GitLab login silently got a
  GitLab they had never named. It now follows the login URL as documented.

  **Operators:** if you run against a GitLab other than `gitlab.com` and have been relying on the
  shipped default rather than setting `GITLAB_DEFAULT_SERVER_URL` yourself, set it (or
  `GITLAB_OAUTH_BASE_URL`) before upgrading — otherwise sync will move to `gitlab.com`.

- The instance-admin console now opens on an **overview dashboard** instead of a blank page: whether
  delivery is running, how many workspaces and memberships the instance has, and the latest
  authentication activity — each tile linking to the page that manages it. The sidebar is grouped
  (Access, Practices, AI, Operations) rather than one flat list.

  A new **Instance settings** page carries the emergency **silent mode** switch. While it is engaged,
  Hephaestus posts nothing outward anywhere on the instance — no practice feedback on pull requests,
  merge requests or issues, no Slack messages, not even the 👀 acknowledgement on a `/hephaestus review`
  comment — and a banner across the console says so, naming who engaged it and why. Engaging takes one
  click and an optional reason; releasing asks you to type "release", because resuming delivery for
  every workspace at once deserves more thought than pausing it. Both directions are recorded on the
  audit log.

  Silent mode holds feedback back rather than throwing it away: reviews keep running and their observations
  are still saved and marked as withheld, so nothing is lost — but they are not posted retroactively
  when you release it. Workspace settings are untouched throughout and apply again immediately.

- The application-server, application-worker and webhook-server containers now have explicit memory
  limits, so each JVM sizes its heap for its own container instead of the whole host. Co-located
  services no longer oversubscribe host memory and push the box into swap.

  **Operators:** defaults are application-server 5 GB, application-worker 3 GB and webhook-server 2 GB,
  overridable via `APPLICATION_SERVER_MEM_LIMIT`, `APPLICATION_WORKER_MEM_LIMIT` and
  `WEBHOOK_SERVER_MEM_LIMIT`. Keep the sum under the host's RAM; raise them on larger hosts. A host
  sized for the old advice will not fit these limits — the single-server install guide states the
  floor.

- Instance administrators can now register OpenAI and other OpenAI-compatible endpoints — including
  self-hosted gateways such as vLLM — under Instance admin → AI models, set a
  price per model, and share individual models with workspaces. Workspaces can instead connect their
  own provider ("bring your own AI provider") to run practice review and the mentor on their own
  account. API keys are never exposed to a workspace or a sandboxed agent — they stay server-side
  behind the LLM proxy, which is now the only path a sandbox has to a provider.
  Interactive mentor conversations reuse a healthy sandbox for faster follow-up turns and replace it
  when its binding changes or its lease expires.

  Monthly budget totals now count only verifiable priced usage. A started attempt with no trustworthy
  usage counters is never folded in as if it cost nothing: it is counted separately and the total says
  how many runs it is missing ("2 runs aren't counted in these totals"), so an understated figure
  declares itself instead of reading as complete.

  **Operators:** remove `HEPHAESTUS_WORKER_LLM_BASE_URL`, `HEPHAESTUS_WORKER_LLM_API_KEY`,
  `HEPHAESTUS_SANDBOX_LLM_PROXY_ENABLED`, and every `AGENT_DEFAULT_CONFIG_*` variable from your
  deployment (they are now ignored), then register your OpenAI-compatible endpoint(s) under Instance
  admin → AI models.

- AI proxy latency and errors are now broken down by the API contract a call was made under —
  `openai-completions` or `openai-responses` — instead of by a fixed provider name. Naming a provider
  stopped being meaningful once any OpenAI-compatible endpoint can be registered, since two endpoints
  from the same vendor can speak different contracts and one gateway can front several vendors. Four
  new counters also make refusals visible: calls blocked by a spending cap, calls refused because they
  could not be billed, and responses whose usage counters could not be read or were not provided at all.

  **Operators:** the `llm.proxy.duration` and `llm.proxy.errors` metrics keep their names but are now
  labelled `apiProtocol` rather than `provider`. A dashboard or alert that groups or filters on
  `provider` matches nothing after upgrading — it goes blank rather than erroring, and an alert that
  stops firing looks like an alert that is satisfied. Update those queries before you upgrade. Log
  searches on the `proxy.provider` field need the same change, to `proxy.apiProtocol`.

- The instance-wide AI settings are now configurable from the environment and validated at startup, and the AI admin endpoints are served only by the application server.

  Three new optional variables, all with working defaults, are documented in the shipped configuration: `HEPHAESTUS_LLM_DISPLAY_CURRENCY` (unset), `HEPHAESTUS_LLM_EGRESS_ALLOW_LOOPBACK` (`false`; never turn this on in production) and `HEPHAESTUS_LLM_FX_DAILY_URL` (the European Central Bank's daily file; override only on an air-gapped instance mirroring it internally). A display currency this instance cannot convert to now fails startup with a message naming what is accepted, rather than booting and silently showing USD only. This release supports `EUR`. No action is required to upgrade.

- LLM spend can now be shown with a euro estimate beside the US dollar figures. Dollars remain what is billed, capped and recorded — the euro number is a clearly labelled estimate converted with the European Central Bank's daily reference rate, and every screen states the date of the rate it used. A closed month is shown with a rate from inside that month, so its estimate never changes after the fact, and if rates cannot be refreshed for a week the estimate disappears rather than quietly drifting.

  It is off unless you ask for it: set `HEPHAESTUS_LLM_DISPLAY_CURRENCY=EUR` to switch it on, and leaving it unset changes nothing. Once set, the application server fetches the ECB's free daily reference rates once each weekday — no API key, and no outbound request from the worker or webhook containers.

- A review somebody asks for by hand is now recorded under its own name instead of one that reads like GitHub's "a reviewer was requested" event. Existing history and any practice set up to watch it are moved to the new name on upgrade; nothing needs re-requesting.
- Practice-review screens now consistently call a recorded measurement an **observation** and the intervention derived from it **feedback**. Headings, filters, empty states, deletion warnings, and user documentation use the same terms. Old bookmarked web pages under `/admin/practices/reviews/findings` redirect to their observation equivalents.

  **API clients:** observation payloads now use `artifactKind`, `summary`, `evidenceRationale`, and `deliveredFeedback` in place of `artifactType`, `title`, `reasoning`, and `guidance`. They also expose the observation's origin and claim currentness. The model-reported `confidence` field is removed because it was not a calibrated measurement. The removed API fields have no aliases; the bundled web app already uses the new contract. See `MIGRATION.md`.

- Adds a sort to the practice-review observations list, so you can put the most actionable observations at the top — shortfalls first, worst severity down to informational, then strengths — instead of always reading in date order. The chosen order travels in the URL, so a link to "the worst of last week" opens the same way for whoever you send it to.
- Practice reviews now distinguish a missing review occasion from evidence that cannot support a conclusion. `NO_REVIEW_OCCASION` means the work contains no subject for that practice; `INSUFFICIENT_EVIDENCE` means the subject exists, but the available evidence cannot settle it. The latter records the open question and the existing evidence that would settle it, while the former records the fact that rules the practice out. Required evidence that is unavailable, stale, partial, redacted, or failed stops the practice before an observation is created rather than being mistaken for either result.

  Every observation also records what occasioned it — a review triggered by the work itself or one requested by a person. Trends, summaries, and mentor context compare like occasions, so a bulk review of older work does not masquerade as a change in someone's practice.

- Setting up when a practice is reviewed now shows the life of the work instead of a grid of
  checkboxes. The occasion draws the moments that kind of work actually offers — a pull request
  starts, churns while it is open, and ends by being merged or closed; a document is published,
  changes and is archived; a conversation settles — and a moment that recurs says so, so binding
  "New commits pushed" no longer quietly means a review on every push.

  Choosing what a review reads is one line per source, grouped into the work itself, its
  surroundings, and what has already been said to this person, with a Required / Context / Off
  switch on each — where a pull request previously offered eleven paragraphs of prose to scroll.

- Practice evidence is simpler to author and harder to get wrong. Saying what a practice needs is now a single choice per source — required, optional context, or not used — which settles whether the practice can be measured at all, and how completely a source must be captured is fixed by the source itself rather than restated on every practice that reads it. The named evidence profiles are gone; the sources a practice can name follow from the kind of work it reviews.

  Two behaviour changes come with it: a review of a chat thread now waits for the whole thread rather than judging a fragment, and a practice that reads review comments is skipped when the comments could not be collected instead of being reviewed as though there were none. Both keep a collection problem from being recorded as something a developer did.

- A newer message about a habit now replaces the one still waiting to be read, instead of stacking
  beside it — so you are left with one current message per habit rather than a pile of near-duplicates
  from every review that ran this week.

  Nothing you have already read is ever rewritten. If a message reaches you before the next review gets
  to it, that message keeps its place and the new one is written beside it, linked to what it follows,
  so a habit reads as one thing raised over time rather than as unrelated advice.

- A practice is now reviewed on one occasion rather than a numbered list of them. Every practice shipped with Hephaestus already used exactly one, and where its authors wanted different evidence at a different moment they wrote a second practice — so the second occasion was a setting nobody used and everybody had to read past. To read different evidence at a different moment, write a second practice.

  Asking for a review by hand is no longer offered as a moment to tick. It never was one: a review somebody asks for reads everything the practice can read, whatever state the work is in. The screen now says that where the button lives instead of in the list of moments it is not part of.

  The evidence control says what it does. "Can say what is missing" became "May claim something is absent", and each source now shows the bound it is captured against — up to the 500 most recent inline comments, for instance — at the moment you decide, rather than on the review that later refuses to run.

- A practice can now be turned down without being turned off, and it is one decision instead of one per
  practice. A workspace says how far reviews go on their own — **Off**, **Propose** (it reviews the
  work and records everything it sees, and sends nothing to anyone) or **Deliver** (it sends the
  feedback) — and every area and practice follows that until you say otherwise. An area can override the
  workspace, a practice can override its area, and anything you have not decided shows as inherited,
  naming the level it came from and offering a way to reset it.

  Turning a practice down to Propose keeps its measurements unbroken, which turning it off does not: a
  practice that stops being reviewed leaves a gap in its own history that later reads as a change in the
  team's behaviour. Nothing a quiet practice held back is lost either — the work's review activity shows
  it as reviewed, with what it saw, nothing delivered, and the setting named as the reason.

  The **How much** section of Review, under Administration → Practices, is where all of this is set. A
  line that stays on screen counts how many practices sit at each setting, so you can see what a
  workspace is actually doing without scrolling the list; practices are grouped by area with each area's
  own counts; a filter narrows the list to just the exceptions somebody set by hand; and a whole area,
  or a filtered selection, can be moved in one action.

  Nothing changes on upgrade: a practice that was reviewed and delivered before goes on doing both, and
  one that was switched off stays off.

- Reviewed work is named the same way everywhere. A practice, a review run and a recorded observation
  all now identify what was reviewed by one name each — `scm.pull_request`, `scm.issue`,
  `chat.conversation_thread` — instead of two internal vocabularies that had already drifted apart — a chat thread was called one
  thing where reviews are stored and another where they are run. The bundled practice catalog, the API
  and the admin screens use the new names.

  **Operators:** this is a one-way change — the upgrade rewrites the names in place, so rolling the
  release back requires rolling the database change back with it. Two effects are
  worth knowing about while the first reviews run afterwards. A piece of feedback that was already
  posted on an open pull request or thread may be posted once more rather than updated in place, since
  what ties a re-review to an earlier one is derived from the old name. And practice review rules are
  re-fingerprinted on the first start after the upgrade, so a practice can briefly show as differing
  from its Hephaestus default until that finishes.

- Administration → Practices is down from five entries to three: **Practice setup** (what we look for), **Review** (how it behaves here), and **Practice reviews** (what actually happened). _Review autonomy_, _Review settings_ and _Review past work_ are now the **How much**, **When and where** and **Past work** sections of the one Review page, which opens with a line telling you whether this workspace is reviewing anything at all — the fact all three sections depend on and none of them used to state. The recurring check over recent work moved to **When and where**, beside the other things that start a review, because it is a standing policy rather than a campaign over history; **Past work** now holds only the one-off priced campaign. The review model is shown read-only under **How much**, since nothing on that page runs without one.

  Bookmarks and links to the three retired pages redirect to the section that absorbed them, so nothing 404s and nothing is required of you at upgrade.

- The AI area of the API now says one thing one way. Every address in it is either `llm/…` (the models
  and what they cost) or `agents/…` (the things that run them); the `ai-settings` container is gone, and
  "BYO" is gone from every address, request field and label — a workspace's own connected provider is
  called exactly that, in the API as well as on screen. (The audit log is append-only, so entries it
  already wrote keep the name they were written under.) The two monthly spend caps are also the same
  instrument: an instance admin's cap on a workspace and that workspace's cap on its own provider have
  the same address shape and the same request body, `{ "monthlyBudgetUsd": … }`, differing only in who
  is allowed to set them.

  **Operators:** the addresses below existed in the previous release and have moved or been removed.
  There are no redirects or aliases — a script calling an old address gets a 404, so update it before
  upgrading.

  | Was                                                                                                         | Now                                                             |
  | ----------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------- |
  | `GET /workspaces/{slug}/agent-jobs…`                                                                        | `GET /workspaces/{slug}/agents/jobs…`                           |
  | `GET /workspaces/{slug}/ai-settings`, `PATCH …/ai-settings/practice-review`                                 | `GET`/`PATCH /workspaces/{slug}/practices/review-settings`      |
  | `/workspaces/{slug}/agent-configs…`, `PUT …/ai-settings/practice-config`, `PUT …/ai-settings/mentor-config` | removed — a workspace's AI setup is one binding per purpose now |

  If you read `GET /ai-settings` for `practicesEnabled` / `mentorEnabled`, take them from the workspace
  itself (`GET /workspaces/{slug}`); the review-settings response carries the review policy only.

  The rest of the AI area is new in this release rather than moved, so nothing calls it yet:
  `GET /admin/llm/usage`, `PUT /admin/workspaces/{slug}/llm/budget`, `GET /workspaces/{slug}/llm/usage`,
  `PUT /workspaces/{slug}/llm/budget`, `GET /workspaces/{slug}/llm/settings`, and the per-purpose
  bindings — `GET /workspaces/{slug}/agents` to list them, `PUT`/`DELETE
  /workspaces/{slug}/agents/{purpose}` to set or clear one.

  The workspace console's retired `/w/{slug}/admin/ai/*` browser URLs no longer redirect either; those
  pages have been at `/w/{slug}/admin/models` and `/w/{slug}/admin/practices` since the previous
  release.

- Practice setup now shows how far reviews go without you on each practice, without letting you change it there. Each row reads out the tier in force and the level that decided it — "Follows Testing", "Follows the workspace default", or "Set for this practice" — and links to **Review → How much**, which is now the only place the tier is set. Previously the same field had two editors, and because the picker on Practice setup showed the value in force with nothing saying where it came from, choosing a tier there quietly pinned an exception to that one practice and undid the workspace answer you had just set.
- Instance administrators can now see what each workspace spent on AI in a given month, and set a
  monthly spending cap per workspace. Once a workspace reaches its cap, practice reviews and the mentor
  replies pause for the rest of the month — so one runaway workspace can no longer quietly consume the
  whole instance's AI budget — and they resume on their own when the next month begins or when an
  administrator raises the cap. Changes to a cap are recorded in the audit log alongside other
  administrative changes.

  Workspace administrators get a matching view for their own workspace under Administration →
  "AI usage": total spend for the month, a breakdown by day and by kind of work (pull-request reviews,
  issue reviews, conversation reviews, and mentor conversations), and their current cap, which they can
  see but not raise. Mentor conversations are included in these totals for the first time. Where a
  started attempt has no trustworthy usage counters or legacy price snapshot, it is counted separately
  and flagged, so it is clear when a total is understated rather than silently wrong.

- Workspace admins can now move practices between areas or **Unassigned**, and manage the practice
  catalog on narrow screens. Moves and deletions are preserved when the application
  restarts, definition changes appear in the configuration audit trail, and catalog edits update in
  place.
- Workspace admins can prepare practices, model assignments, and review rules before starting
  practice reviews. Turning practice reviews off now prevents new reviews across every work type.
- The practice review screens are rebuilt around what an operator is trying to find out.

  Observations, Delivery and Reviews are now one readable list each, on any screen size, instead of a
  wide table and a separate card list that showed different things. A piece of feedback is listed by
  its opening words rather than by "Feedback for {person}", so twenty-five rows no longer look
  identical. You can filter any of the three by one person, and by a date range, from the toolbar —
  severity and practice status are there too, rather than behind "More filters".

  Opening an observation, a piece of feedback or a review now shows what used to be inside a collapsed
  "Technical details" drawer: which review produced it (as a link, not an identifier), and for a
  review, the model it used and how many tokens it read and wrote. Its configuration is one **Copy
  configuration** button. The evidence behind an observation says which source each passage came from
  in plain words instead of repeating a contract identifier under every quote, and shows a file and
  line only where that location is a real one you could open.

  Links to the old observations address redirect to the new one, keeping any filters in the URL, so
  existing bookmarks keep working and nothing is required of you at upgrade.

- An instance administrator can now enter a workspace directly through owner impersonation, and every such entry is recorded in the audit trail.

  **Operators:** if you run this project's pull request preview stacks, the optional `PREVIEW_SEED_SOURCE_CONTAINER`, `PREVIEW_SEED_SOURCE_USERNAME` and `PREVIEW_SEED_SOURCE_DATABASE` variables override the PostgreSQL source when its Compose names differ from the defaults.

- A deployment's message-queue consumers no longer outlive the deployment itself. Consumers were kept forever, and nothing else removes one, so every stack that shared a broker and was deleted rather than shut down — a pull request preview, a throwaway test environment — left its consumers, and backlogs that would never drain, behind for good. They now expire on their own once nothing has been connected to them for long enough.

  **Operators:** `HEPHAESTUS_INTEGRATION_CONSUMER_INACTIVE_THRESHOLD` defaults to `30d`, where it previously meant never. It measures time with nothing connected, not time without traffic — a running deployment resets it continuously even while its queues are silent, so no restart, deploy or incident reaches it. Set something far shorter, such as `72h`, on any disposable stack that shares a broker. If your deployment may be offline for longer than the threshold and must resume exactly where it left off, set `0s` to switch expiry off. Values between `0s` and `1h` are now rejected at startup rather than quietly expiring a consumer across an ordinary restart.

- Workspace admins can now schedule a recurring check that reviews recent work even when nothing announced it. Until now a review only started when a provider sent an event, somebody asked by hand, or an admin ran a one-off campaign — so a pull request whose webhook was lost was never reviewed, and nothing recorded that it had been missed. Set a daily or weekly check under **Review → When and where**, choose how far back it reaches, and anything overlooked gets picked up on the next pass.

  Work the check finds counts exactly like work a live event triggered, because the window is deliberately bounded to the last few days: at most twice the cadence, and never more than a week. Reviewing further back is still the separate one-off campaign, which stays out of your live trends. Work already reviewed is never paid for twice, so overlapping windows cost nothing.

- When a review does not run, Review activity now offers the way to fix it instead of naming it. A refusal that a workspace admin can undo — no model set up for reviews, practice reviews switched off, work outside the review scope, every watching practice turned off, a spent AI budget, and the rest — carries a link straight to the screen that changes it, both on the timeline and on the answer you get back from **Review this now**. Refusals nobody can act on, such as a cooldown that expires or an hourly allowance that refills, stay a plain sentence, and members who are not admins are not shown links they cannot open.
- Refuses to start a worker whose liveness heartbeat is slower than the lease it renews. Such a worker was judged dead while it was still running, so its in-flight reviews were requeued onto a sibling and the same work ran twice at double the model spend.

  **Operators:** the shipped default needs no change. If you override `hephaestus.agent.heartbeat-interval`, it must now be at most 30s; a larger value fails startup with the limit in the message instead of silently duplicating work.

- Automated code review can now read the rest of the repository at the reviewed commit, not just the changed lines, so feedback about a change accounts for the code it calls into. Practices that review a diff pick this up automatically; a workspace whose repository is not mirrored still gets the review, without the surrounding code.

  Reviews also stop making claims their evidence cannot support: the limits an author records on a practice — that a diff cannot show how the code behaves once deployed, for instance — now reach the reviewing model.

- Practice-feedback opt-outs now apply to authored issues as well as pull and merge requests, and new feedback comments link to the personal **Comments and Slack reminders** setting.

  **Operators:** update API clients that read or write user settings or account exports from `aiReviewEnabled` to `practiceFeedbackDeliveryEnabled`.

- Retires named agent configurations. A workspace's AI setup is now exactly one model binding per purpose — practice reviews and mentor — edited on the **AI models** page, instead of a list of named configs plus separate pointers designating which one each feature used.

  Every configuration that was in use is carried across the upgrade: its endpoint, model name, API key and its timeout, concurrency and internet limits all reappear on the workspace's AI models page as a connection, a model and a binding, under the name the configuration had. That covers both the ones a workspace explicitly pointed at and the ones that were simply switched on — including anything set up through `AGENT_DEFAULT_CONFIG_*`, which never wrote a pointer. No key you were using has to be re-issued. A configuration that was both switched off and unreferenced is dropped, because nothing could reach it.

  **Operators:** two things need your attention after upgrading. (1) Everything carried over arrives **switched off**, so practice reviews and the mentor do not run until you review each workspace's AI models page and enable it. That is deliberate: the endpoint a configuration really called was set by an instance-wide environment variable that is not in the database, so re-enabling on your behalf could silently send a workspace's traffic and its key to a different address than before. The deploy log names every workspace that needs more than a switch — a placeholder endpoint or model id to replace, reviews that used to run on several configurations at once, or a dropped configuration whose key you may want to revoke. See `MIGRATION.md`. (2) The `/agent-configs` endpoints and `PUT /ai-settings/practice-config` / `PUT /ai-settings/mentor-config` are gone; use `GET /workspaces/{workspaceSlug}/agents` to list a workspace's bindings and `PUT` or `DELETE /workspaces/{workspaceSlug}/agents/{purpose}` to set or clear one. There is no `GET` on the `{purpose}` address — reading one binding means reading the list. Agent jobs report the model they ran on rather than a config name. Any script calling the removed endpoints must be updated before upgrading.

- Only people the work belongs to can now ask for a review of it. A `/hephaestus review` comment on a merge request is carried out when the commenter is the author or an assignee of that merge request, or a workspace admin; anyone else's command is declined and logged. Previously any account that could comment could start a review of anybody's work, and the coaching it produced went to the author rather than to whoever asked.

  Requested reviews are also now visible in the artifact trace, which says that a person asked and what came of it, and their observations are kept out of the live trend line — a review somebody asks for is about work they were already unsure of, so counting it alongside automatically triggered reviews made a workspace's numbers look worse than its work was.

- Adopting Hephaestus no longer means starting from zero. Workspace admins get a new **Review past
  work** page under Practices that measures work which already existed — "review the pull requests of
  the last 30 days" — so a workspace has a baseline from day one instead of waiting weeks for one to
  accumulate.

  It is deliberately a two-step decision, because it can spend real money. Choosing a range only
  produces an estimate: how many pull requests or issues are in scope, and roughly what reviewing them
  will cost, based on what this workspace's own reviews have actually cost. Nothing is submitted until
  you confirm that estimate, and the confirmation is recorded on the audit log against the admin who
  gave it.

  While it runs you can watch it and stop it. If the monthly AI budget runs out part-way, the campaign
  **pauses and resumes** where it stopped — it never quietly skips the work it could not afford. When
  it finishes it says plainly whether the baseline is whole: the items it could not review are counted
  and reported separately from the ones it deliberately walked past, so a campaign that hit errors
  cannot announce itself complete over a baseline with gaps in it.

  The observations reach the developers they are about. They flow through the same reads as live feedback —
  the reflective read model, the mentor's history of what it can refer to, and the earlier observations
  a later review is given — each carrying what occasioned it, so a surface can say an item came from a
  review of past work rather than passing it off as something that just happened. The admin observations
  list can filter on the same thing: live, requested by hand, or from a campaign.

  Two things a campaign deliberately does _not_ do:
  - **It says nothing on the work itself.** Commenting on pull requests that were merged months ago
    would notify everyone still subscribed to them about work nobody can act on. Backfilled observations
    are measured and recorded, and delivered nowhere.
  - **It is kept out of your live trends.** Older work has been polished since it was written, so
    mixing the two would show a dramatic improvement on the day you adopted Hephaestus that nobody
    actually made.

  Each artifact is measured once, in the state captured when the campaign runs. Nothing here can reconstruct how a pull request
  looked while it was being worked on — no draft history, no edit history, no review-thread timing is
  retained — so a backfilled measurement describes the work as it is now, not as it was.

- Practice reviews now see what earlier reviews already found and already said. A review triggered by one pull request, issue, document or thread only ever sees that one event, which meant every review started from zero and re-raised advice a developer had already been given. Each review is now also given the observations earlier reviews recorded about the same person and the feedback that was already delivered to them, so it can tell a first occurrence from a recurring one, and can stop repeating a point that has already been made twice. Claims about the earlier record are held to the same rule as everything else — a review must quote what it was actually shown, so it cannot invent a past observation to make a pattern look worse than it is.
- Automated practice reviews now see everything Hephaestus has collected about the work under review,
  not a subset chosen ahead of time. Until now each review was handed only the sources the practices in
  scope had declared, which meant most reviews never saw the rest of the project's issues and pull
  requests at all, and only some saw the repository, the wiki documents, or the conversation on the
  pull request. Reviews can now read all of it and cite any of it, so judgements that depend on
  context outside the change — whether the work is already tracked elsewhere, whether a linked design
  doc says what the change claims, what the code a changed line calls into actually does — no longer fail for want of context that Hephaestus already holds.

  This changes nothing about what is collected or kept: every one of these sources was already gathered
  and stored for every review; the cut only decided what the reviewing model was shown. Sources still
  require an unexpired use decision before they are read, a source with no collector in a deployment is
  reported as such rather than silently missing, and a practice whose required evidence did not arrive
  is still skipped rather than reviewed on a guess.

- Practice reviews no longer go missing when Hephaestus was briefly unable to run them. A review that
  could not start because the workspace was paused, its AI binding was switched off, its monthly AI
  budget was spent, or its chosen model had been removed is now picked up automatically once the block
  is lifted, instead of being silently dropped with nothing left to retrigger it.

  A merge request that leaves draft while Hephaestus is catching up on missed activity is now reviewed
  as ready. Previously that transition was noticed and then discarded, and because the merge request
  already looked up to date afterwards, no later event could recover it.

  Repeated deliveries of the same event from GitHub or GitLab no longer start the same review twice. A
  redelivery used to be recognised only while the earlier review was still running, so one arriving
  after it finished paid for the whole review again; the review cooldown minutes are now purely a rate
  limit rather than the last line of defence.

  How long a blocked review keeps waiting is configurable, and the defaults need no action: it is
  re-attempted hourly and given up on after seven days.

- Instance Silent Mode now fails closed and enforces the brake at every GitHub, GitLab, and Slack
  delivery gateway. Suppressed feedback remains auditable but is never replayed when the brake is
  released, and stale admin pages can no longer release a newer incident response.

  **Operators:** New installations and upgrades whose Silent Mode setting was never explicitly changed
  start engaged. On production, verify workspace delivery settings before releasing the brake from
  **Instance admin → Settings**; leave it engaged on staging clones and during disaster-recovery drills.

  **API clients:** Replace `PUT /admin/settings/silent-mode` with `PATCH`; the `PUT` operation has been
  removed.

- When you tick "can say what is missing" for an evidence source while editing a practice, the editor now
  tells you how much of that source a single capture actually takes — "up to the 500 most recent inline
  comments, beyond that the capture is reported as partial", and so on for every source. That bound is
  what decides whether the claim holds, and until now it was the one thing the screen did not say.
- When a review does not start because the workspace has no AI model set up for practice review, it now says so. It previously reported that every practice watching the work was switched off, which sent operators to the practice catalogue when the fix was in Administration → AI models. The same correction applies to a paused backfill. Occurrences already recorded under the old reason are relabelled on upgrade.
- The hourly allowance on hand-requested reviews is now yours to set. It is the only limit keyed on a
  person rather than on a piece of work, so it is the one that catches somebody asking for a review on
  twenty colleagues' merge requests — the per-work cooldown does not, because those are twenty different
  pieces of work. Two smaller review behaviours become settable at the same time: the run-to-run progress
  footer with its re-review reply, and dropping points an author has already disputed or marked not
  applicable.

  Defaults are unchanged, so an upgrade behaves exactly as before.

  **Operators:** all optional — `PRACTICE_REVIEW_MAX_REQUESTS_PER_REQUESTER_PER_HOUR` (default `5`, `0`
  removes the limit), `PRACTICE_REVIEW_PROGRESS_FOOTER` (default `false`),
  `PRACTICE_REVIEW_REACTION_SUPPRESSION` (default `false`).

- The limits on reviewing work that already existed are now yours to set. A backfill campaign's ceilings
  — the longest window it may cover and the largest number of items it may be confirmed for — and the
  batch size and pricing window it works from can be configured per deployment instead of being fixed at
  the values the product shipped with. The same is true of the pending-review queue: how long a review
  waits before it is offered again, how long it keeps waiting before it is retired, and how many are
  re-offered per pass.

  Defaults are unchanged, so an upgrade behaves exactly as before.

  **Operators:** all optional — `PRACTICE_REVIEW_BACKFILL_MAX_WINDOW` (default `400d`),
  `PRACTICE_REVIEW_BACKFILL_MAX_ARTIFACTS` (default `5000`), `PRACTICE_REVIEW_BACKFILL_BATCH_SIZE`
  (default `25`), `PRACTICE_REVIEW_BACKFILL_COST_HISTORY_WINDOW` (default `90d`),
  `SIGNAL_LEDGER_PENDING_RETRY_AFTER` (default `1h`), `SIGNAL_LEDGER_PENDING_LAPSE_AFTER` (default `7d`),
  `SIGNAL_LEDGER_SWEEP_BATCH_SIZE` (default `200`).

  Two smaller changes for anyone driving the API directly: creating a backfill campaign or a sweep
  schedule now returns the address of what it created, and being told "this workspace already sweeps that
  kind of work" is now its own kind of conflict rather than being reported as a campaign conflict.

- The instance-admin console now has a single "Audit log" with two tabs, "Access" and "Settings",
  instead of two separate pages, so there is one place to answer "who did this,
  and when". Both tabs share the same filter bar: filters accept several values at once (for example
  feature-flag _and_ role changes in one view) and the whole selection now lives in the address bar, so
  a filtered view can be pasted into a ticket or a chat and reopens exactly as it was — including links
  shared before a filter value was renamed, which now open the log unfiltered rather than an error page.
- Practice authoring is now framed as AI-supported practice mentoring. An author states one observable
  habit and then chooses how it is supported: **AI-supported mentoring**, **Human review needed**, or
  **Guidance only**. That choice governs only what Hephaestus may review; it never limits what a
  developer, a peer or a human mentor can observe.

  Review timing and evidence are now stated per occasion, so a practice can ask for different evidence
  when work arrives than when it is merged, with a recommended timing and evidence set covering the
  common path.

  Required evidence that is missing, that could only be captured in part, or that turned out to be
  empty makes Hephaestus skip the practice and say which, instead of guessing from what it had.

  After practice review and its model are enabled, the shipped pull-request and issue practices need no
  additional evidence configuration.

  **Operators:** if Outline is enabled, set the same `HEPHAESTUS_INTEGRATION_OUTLINE_ALLOWED_ORIGINS`
  value on the server, worker and webhook roles, then restart all three. An empty list blocks Outline
  connections, sync, webhook collection, evidence projection and identity linking. See `MIGRATION.md`.

  **API clients:** the AI purpose that runs practice reviews is renamed, as are the ambiguous review
  fields; the names are in `MIGRATION.md` and the removed ones have no aliases.

- An ingestion outage is no longer silent. The readiness check reported only that the process had started: the checks that know whether webhooks can be received, whether the message consumer is connected and whether reviews can run were meant to be part of it and never were. A deployment whose message broker had stopped accepting writes kept answering healthy while it dropped every delivery from GitHub, GitLab, Slack and Outline. Readiness now reports all of them, which is what makes an alert on it possible.

  The server also counts webhooks that were lost rather than how close a stream is to being full: if a message is deleted before the consumer that needed it has read it, that is recorded, named, and logged as an error — the one thing nobody can recover from afterwards.

  **Operators:** readiness now fails while the message broker is unreachable, which on a container that also serves the app takes it out of load-balancer rotation until the broker recovers. If you treated readiness as a liveness signal, it now reports operational dependencies too. Alert on `webhook.stream.unacknowledged.deletions` — any increase is webhook data that is gone for good — and on `webhook.stream.poll.age` beside it, because a check that cannot reach the broker reports no loss and no loss the same way.

- Webhook message streams can no longer fill the disk and take ingestion down with them. They were bounded only by a message count, which says nothing about storage: one deployment's GitHub stream reached 32.3 GB at exactly its cap, filled the host, stopped the broker writing, and dropped every inbound webhook until the broker was restarted by hand.

  Each stream now states both of its bounds: how long a delivery is kept at most, and a disk ceiling under that. Which one you actually get depends on your traffic — at low volume the time limit is delivered in full, at high volume the disk ceiling recycles the stream sooner — and the server reports the answer for your deployment as the age of the oldest message it still holds. It refuses to start if the streams together are allowed more than the broker's own budget. Lowering a limit also takes effect on a stream that already exists, instead of being reported and ignored; a change that would delete messages already stored is held back and logged with exactly what it would cost until you allow it, and a change that would leave a stream with no limit at all is held back regardless.

  Deliveries larger than the broker will carry are no longer accepted and then lost at publish: the broker is configured to take everything the receiver admits, and the receiver says so loudly if the two disagree.

  **Operators:** `NATS_JS_MAX_FILE` is **removed** and nothing reads it any more. Replace it with `NATS_JS_MAX_FILE_BYTES`, in bytes — a deployment that leaves the old variable set silently drops to the new 16 GiB default instead of the 50 GB it had. Set it below the free space on the broker's volume, and keep the per-stream ceilings totalling under it or the server will not start. The 180-day retention limit is unchanged, but a busy GitHub stream now recycles on disk well before that; `HEPHAESTUS_WEBHOOK_STREAM_MAX_BYTES` and the new `HEPHAESTUS_WEBHOOK_STREAM_MAX_BYTES_GITHUB` set that ceiling. A stream already larger than its new ceiling stays as it is and logs what bounding it would delete, until you set `HEPHAESTUS_WEBHOOK_STREAM_ALLOW_DESTRUCTIVE_LIMIT_UPDATES=true` once. Applying a bound deletes the excess before the broker replies, so on a very large stream raise `HEPHAESTUS_WEBHOOK_STREAM_LIMIT_UPDATE_TIMEOUT` (default `5m`) to give it room. See MIGRATION.md.

- You can now find out why Hephaestus said nothing about a piece of work. Open the trace for a merge
  request, issue or document and every practice your workspace runs against that kind of work is listed
  with what became of it — reviewed, waiting on a budget that refills, skipped because the change is
  outside the branches you review, not measurable because the diff was only captured in part, or turned
  off. A practice that is waiting for an integration nobody has connected yet says so and names the
  integration that would wake it up.

  There is also an index of everything the workspace recorded something about, built from what arrived
  rather than from what was reviewed, so work that was never reviewed appears in it too.

  Measurement and delivery are reported separately: a practice can be assessed and deliberately quiet —
  set to Propose, or after somebody disputed the last piece of feedback — and the trace shows
  both the measurements taken and the reason nothing was sent.

  Any workspace member can read a trace, not just an admin.

- Workspace practices and areas now show where they came from: whether they still match the instance
  catalog, have been changed locally, or have review rules or area details that differ from the current
  instance catalog. A workspace's copies are still never rewritten from above — this only makes it
  possible to see when they have drifted.
- Workspace owners can now permanently delete a workspace from its Danger Zone after reviewing the
  consequences and typing its slug. The flow links to the available personal data export and makes
  clear that content already posted to external providers and operational records remain. Deletion removes locally stored integration data and credentials and is blocked while integration sync or
  AI work is active.

  The workspace status endpoint no longer lets administrators bypass the owner-only deletion check by
  setting the status to `PURGED`.

  **Operators:** If automation purges workspaces with `PATCH /workspaces/{slug}/status`, switch it to
  owner-authenticated `DELETE /workspaces/{slug}`.

- Workspace administrators can now cap what their own connected AI provider spends each month, under
  Administration → "AI usage". It is their own money, so it is theirs to set, change, or remove — and it
  is separate from the budget the instance administrator funds and sets for shared models. The two
  never add up and never pause each other: if the shared-model budget runs out, work on the
  workspace's own provider keeps running, and vice versa.

  The usage page now shows each cap on its own meter, warns at 80% with a projection of when this
  month's pace would reach it, tells you whose cap paused what and who can lift it, and reports the
  average cost per review or mentor turn alongside the monthly totals. Raising or removing either cap
  now resumes the work it paused within about a minute, instead of leaving it queued for up to an
  hour. The instance overview gains a read-only column showing which workspaces have capped
  themselves, how much of each cap is used, and which cap paused a workspace.

  The budget an instance administrator sets for a workspace bounds only work on _shared_ models — the
  spend the instance is billed for. Work a workspace pays for through its own connected provider is
  bounded by that workspace's own cap. Neither cap is a way to stop all AI work in a workspace; the
  workspace's status and its feature switches are.

- A workspace can now say which of its work gets reviewed at all. Under the practice-review settings,
  name the target branches and the repositories in scope; a review only starts when the pull request or
  issue matches. Leave a list empty and that axis is unrestricted, so nothing changes for a workspace
  that never touches this.

  This is the setting for "we only review merges into main" or "review the two repositories that matter,
  keep syncing the rest". A practice cannot express it, because a practice is shared and cannot know
  whether your trunk is called `main`, `master` or `develop` — that is a fact about your deployment.

  Names are matched exactly: there are no wildcards, and there is no path filter, because the files a
  pull request changes are not yet known at the point where the decision to review is made. A branch
  list does not restrict issue reviews, since an issue has no target branch.

### Patch Changes

- Fixes valid observations being discarded when a model faithfully copied source text but normalized straight quotes, dashes, or spaces to typographic equivalents. Evidence verification now normalizes only that closed set before comparing the quote with its source; text that is not present in the source is still rejected.
- A practice a workspace has turned off is reported as turned off everywhere, including in the API. It was previously reported as "silenced", which is what a practice set to Propose does — reviewed, but kept quiet — so the two states read as each other.
- The AI console's warnings now name things that still exist. Turning a model or a connection off, or taking a workspace's access away, said "existing configurations will stop" — configurations were removed in this release. It now says what actually stops: practice reviews and the mentor, and what to do to start them again.

  The exchange-rate footnote on the AI usage screens no longer names a rate provider the figures cannot vouch for, and a closed month now quotes the frozen rate it was converted at rather than only asserting that it will not move.

  Add connection, Add model and Manage access now scroll their own contents on a phone, so the title stays put and the save button stays reachable instead of the dialog running off the top and bottom of the screen.

- Fixes AI spend being reported as zero for a run whose agent finished without writing a usage report. The tokens the proxy already saw go out are now billed to the workspace's month, so budget caps act on what was really spent.

  Also fixes a rare failure when changing a model's price while it already had one, and stops two admins editing AI settings, provider connections, or spending caps at the same time from silently undoing each other's change.

- Fixes AI spend being under-reported, often several-fold, on long reviews. A review's own token report only covered the part of its conversation still in memory at the end, so calls the agent made earlier went unbilled while the proxy had already sent them upstream. Spend is now billed from whichever record saw more, and each entry says which one that was.

  Fixes a workspace staying blocked for the rest of the month after a single AI call could not be priced. Add the missing model price and the block now clears by itself within fifteen minutes; the unpriced-events count on the AI spend page also stops disagreeing with what is actually holding the cap shut.

- A single AI run can no longer spend past a workspace's monthly cap. Previously the cap was only re-checked against spend that had already been recorded, so one long run could make many provider calls before any of them counted — a workspace with a $1 cap could reach $100 in one run. Each run is now refused as soon as its own calls have used up the remaining budget.

  Per-run token counts are also attributed correctly when a run is retried: a slow response arriving after its run was requeued is no longer billed to the retry.

  The runs table and run details no longer show a per-run Cost. That number was recorded before AI spend had a ledger, and it was stored at a precision that could not represent cents exactly. Spend now lives on the AI usage page for the workspace and the instance, where it is broken down by month, job type and who pays.

- Operators can now upgrade practice reviews without losing curated overrides or being blocked by one malformed catalogue entry. Worker readiness reports disabled repository evidence and expired review authorization.
- Stops a container log from filling the host disk. The reverse proxy, the maintenance page, the
  database and the release-pin fetcher were the last services still writing an unbounded log, so a
  retry loop — an unreachable certificate authority, a failing signature check, a rejected database
  connection — could grow until the disk was full and took the whole deployment down with it. Every
  container in the stack now rotates its log with the same caps the application containers already
  used. Existing logs are rotated from the next restart; nothing is lost that was going to be kept.
- The instance practice catalog now states whether a pending Hephaestus update changes wording or changes review behavior, instead of distinguishing the two by badge colour alone.

  Practice authoring explains why AI-supported mentoring is unavailable when no model is configured for a work type, rather than offering an option that cannot be selected alongside copy describing a review that will not run.

  Fixes the "Why is human review needed?" field reporting itself as invalid without stating what is wrong, and no longer renders that same reason twice under two different labels.

- The startup error for a wrong-length encryption key now says which length is wrong. It reported only
  bytes, so an operator who had pasted exactly 32 characters — with one accent or umlaut among them,
  which costs more than one byte — was told to produce a 32-byte key while looking at what they
  already believed was one. The message now gives both counts, says which of the two is the problem,
  and repeats the command that generates a valid key.
- The Communication practice area now shows its own icon and colour instead of a grey placeholder. The catalogue gained the area, but the screen that draws it kept an older list and quietly fell back for anything it did not recognise.
- The settings-change audit trail now covers workspace administration, not just AI configuration: a
  member's role being granted, changed or revoked, a member being hidden or unhidden, features being
  enabled or disabled, a practice's review-autonomy setting being changed, the workspace being paused or
  purged, the SCM access token being rotated, and public visibility being toggled are all recorded with
  who did it and the before/after. Credentials are never stored — a token rotation records only that a token was
  rotated, and when. Connecting or disconnecting an integration continues to be recorded on the
  connection's own history.
- Settings and admin pages now maintain consistent spacing across screen sizes, while Mentor and the
  achievement designer use the available workspace without overflow.
- Evidence source descriptions, practice-authoring copy, and review results now use one vocabulary. A review that cannot run reports that it skipped automated review, rather than describing itself as declined or refused, and the practice editor says plainly that choosing a source neither collects nor authorizes it.
- Conversation threads now appear in review activity like every other kind of work: a settled discussion that was reviewed shows the review it started, and one that was passed over shows the reason. Previously chat was invisible there, so a thread nothing happened to left nothing to explain the silence.

  A conversation review stopped by something that later clears — an exhausted AI budget, a practice switched back on — is now retried instead of being lost, and one whose Slack channel loses consent in the meantime is dropped rather than retried.

- Money now reads correctly across the AI usage screens: nothing spent shows as `$0` instead of `$0.000`, an amount too small to show in cents shows as `<$0.01` instead of rounding to zero, and caps drop trailing cents (`$50`, or `$49.50` when you set cents).

  The AI screens now use one word per idea — "shared models" for what your host pays for and "your provider" for what you pay for — instead of nine different names for the same two things. Every cap says who set it, every pause says who can lift it and by when, and warnings arrive before the wall rather than after it. Amber warning text is also darkened so it meets contrast requirements in the light theme.

  Advanced run limits in AI models are now a proper expandable section that screen readers announce, and clearing a timeout or concurrency field shows an inline error instead of silently saving zero.

- Fixes a fresh install failing to start on its very first boot. The application server wrote a
  per-request access log into a `/var/log/hephaestus` volume, and a newly created volume is owned by
  root, so the server could not write there and aborted instead of coming up. Nothing shipped or
  collected those files anyway; the log and the volumes that held it are gone from the compose stacks,
  and the application server no longer writes a line per request at all. Startup problems, errors and
  sync activity still appear in `docker logs`.
- Written documents are called documents wherever they appear. The practice editor's kind-of-work
  picker, the review activity list and its filter showed the raw `docs.document` identifier beside
  "Pull or merge request" and "Issue", and a document's review results carried a chat-thread icon.

  A practice's review-autonomy setting is also called the same thing on both screens that show it: the practice
  catalog and review activity disagreed over what to call the setting that reviews a piece of work and
  then says nothing.

- Workspaces that upgraded with an empty practice catalog receive it on the next start, and workspaces
  created before the catalog existed are matched back to it where their review rules or area details
  still match the bundled defaults.
- Every practice-review result can now be traced back to what produced it: the run records the model
  and prompt version that ran and a fingerprint of the evidence the review actually saw, so a result
  that looks wrong can be told apart from a result produced from different inputs than you assumed.

  Every piece of feedback the instance prepares is also recorded as either delivered or withheld, with
  the reason it was withheld. Feedback that never left the instance no longer looks the same as
  feedback a developer saw and chose not to act on.

- `GITLAB_WORKSPACE_CREATION` and `PRACTICE_REVIEW_FOR_ALL` now do what the documentation says
  wherever you set them. Both were names the shipped compose files translated into something else, so
  on any deployment that does not use those files — Kubernetes, a plain JVM, your own compose — setting
  them did nothing at all and reported nothing. They are now settings the application reads directly.
  The longer `HEPHAESTUS_FEATURES_FLAGS_…` spellings keep working and still take precedence, so
  nothing has to change.
- Fixes practice feedback silently never arriving when a review finishes while a large provider sync is running. The feedback written for the developer themselves, and the mentor follow-ups, are now prepared on their own capacity, and anything that still slips past is picked up and prepared within the hour instead of being lost.
- Feedback written for you now refers to your work by the number, title and link you would recognise,
  so a reference you follow lands on the change it is about. It previously cited an internal storage
  number, which read as a merge request or issue number and pointed at unrelated work — feedback about
  `!22` could arrive naming `#306`. Work that cannot be named — a chat thread, say — is now described
  rather than numbered.
- Feedback on your own practice pages now opens with what moved rather than restating the standing problem.
  A card that says the same sentence every time it is written is a card you stop reading, so it now leads
  with the change — this is the third piece of work, or it was three and is now one, or it has stopped
  happening — and holds back entirely when nothing moved.
- Filters on the practice-review screens say what they filter and can be taken back off. The date filter is now named after the date it narrows — Observed, Composed, Changed, Occurred — and can be cleared from inside the picker; an over-filtered list offers "Clear all filters" instead of only advising you to remove one; on a phone the applied filters appear as removable chips rather than as a count; and the person filter says when a workspace has more members than it can list, instead of answering "no matches" for someone who is simply further down the list.
- Fixes three ways the AI console could mislead you about what it had just done.

  Reopening the spend-cap dialog after the server rejected an amount no longer shows that rejection against an empty field, so the error you see always belongs to the number in front of you. Deleting two models one after the other without waiting no longer re-enables the first row's Delete while its request is still running — which could send a second delete and report a failure for a model that had in fact been removed.

  Adding a connection or a model from the instance console now checks what a workspace admin's form has always checked: a provider URL carrying an API key, a query string or a fragment is refused with an explanation instead of being sent and rejected by the server, and so is a "priced" model whose rates are all zero.

- Saving a task in AI models now shows what you saved. Repointing practice reviews or the mentor at a different model, or changing its timeout, concurrency or internet access, no longer snapped the card back to the previous value under a "saved" message — which invited you to save again and write the old value back over the new one.

  Delete confirmations across the AI screens now close when you confirm them, instead of staying up over the row that just disappeared and offering Delete a second time, which failed and reported an error for a delete that had worked. They can also always be dismissed with Escape or Cancel, including while the request they started is still running.

  On a past month, the note that replaces the cap editor now tells you where to change the cap instead of only saying it cannot be changed there.

- Fixes the workspace AI models page failing to load when a purpose is bound to a model: listing the bindings returned a server error instead of reporting each purpose's model and readiness.

  Also clarifies the message shown when a review is not started — it now names the two causes an operator can act on (the practice-reviews model unbound or turned off, or the workspace's monthly LLM budget exhausted) instead of referring to the retired agent-config concept.

- Fixes several ways the AI console could lose an edit or say something untrue about one.

  Saving practice reviews and the mentor one after the other without waiting no longer re-enables the first card while its request is still running — which looked idle and accepted a second click. Timeout, concurrency and internet-access edits you have open are also no longer discarded when another admin repoints that purpose at a different model.

  On a past month, the amount field in a cap or budget dialog no longer estimates "at today's rate" using that month's frozen rate, and the instance AI usage table now says why the Set budget buttons are absent instead of just leaving a gap. The workspace access dialog can now be closed while its save is in flight, so a provider that accepts the request and never answers no longer traps you in it.

  Turning off a provider connection that has a single model reads as one model rather than "all 1 models", and a connection with no models on it turns off without asking you to confirm something that stops nothing.

- Fixes two ways the instance AI console could leave you stuck without saying why.

  Adding a model with a context window or max-output value the server won't accept now shows the reason under the field it belongs to. Before, "Add model" simply did nothing: the form rejected the value, no request was sent, and nothing appeared on screen.

  Choosing who may use a model now highlights the option you picked — the whole card tints and takes a coloured border, instead of only a small radio dot changing.

- One busy workspace can no longer hold up everyone else's reviews. A workspace sitting at its
  concurrent-run limit with a long queue of practice reviews was repeatedly picked ahead of workspaces
  that had work ready and capacity to run it, so those waited behind reviews that could not start. Work
  is now shared out per workspace and purpose, which is how models are assigned.
- Fixes practice reviews and the Slack mentor reporting themselves as unavailable for workspaces whose model is bound through a workspace's own connected provider: the readiness check failed while loading the bound model instead of answering, so reviews were skipped and the mentor showed as not ready even though the model was configured and working.
- Fixes the release-image pin check rejecting every valid pinned digest, which stopped the
  application server from starting on a fresh deploy that enforces the digest pin.
- Fixes a workspace admin page that any member of the workspace could open by visiting its URL
  directly. The page's actions were already refused by the server, so it showed only errors rather
  than any data, but it should never have been reachable — every workspace admin page now redirects
  non-admins away. Two smaller fixes ride along: an administrator whose role is revoked mid-session
  no longer keeps the admin UI until they reload, and an instance administrator with no workspaces
  yet can once again reach the "Create Workspace" button.
- On GitLab, a review summary that was already posted on an issue is now recognised as such. Previously
  the check only ever looked at merge requests, so an issue whose summary had been posted just before a
  restart could receive a second copy of the same comment. The same check on merge requests now starts
  from the newest comment, so it finds a just-posted summary immediately instead of paging through a
  long discussion and giving up.
- Approving a GitLab merge request now works. The approval was sent to an endpoint GitLab has never
  offered, so every attempt failed; it now goes through GitLab's approval API, and a refusal (for
  example, a bot cannot approve a merge request it opened itself) is reported with its reason.
- Practice reviews are no longer skipped because a pull request or issue has not changed recently. Hephaestus previously treated a record that had not been modified upstream in the last five minutes as out-of-date evidence, which skipped automated review for established repositories and for every review not started by a webhook.

  Reaching a collection limit no longer skips a practice either. A pull request with several hundred review comments, review threads, or linked issues is now reviewed from the evidence that was collected, and the review records that the evidence was partial.

  An issue reference that points outside the repository, such as one tracked in another system, is now reported as unresolved instead of marking the evidence incomplete and skipping the practices that read linked work.

  Practice authors now see clearer descriptions of what each evidence source contains, including the limits that apply to it.

- Every deployment is now clearly identifiable. Outside production the header shows
  an environment pill (Staging / Preview / Local) instead of a raw commit hash, and
  the footer gains a deployment strip — branch, commit (linked to the exact commit),
  and how long ago it was deployed. Production is unchanged: the header shows the
  release version linking to its notes, and the footer stays clean.
- Practice dashboards and mentor summaries no longer include observations from repositories hidden from
  contributions.
- A review can now tell the difference between evidence it looked at and found nothing in, and evidence
  it never got to look at. Sources that turned up empty — a pull request nobody commented on, a project
  with no other tracked work, a change that links no documentation — used to be left out of the
  review's workspace entirely, which looks exactly like a source that failed to collect. They are now
  always present and simply empty, which removes a class of observations that were confidently right or
  confidently wrong for the same reason.

  The trace says one thing about a source rather than three that contradict each other: a source
  nothing captured is reported as not captured, and "captured only in part" and "captured empty" appear
  only where a capture actually happened.

  Where a source must not be empty, that is now enforced: a pull request whose diff turns out to
  contain no changes is skipped rather than reviewed from its title and description alone. A Slack
  thread in a channel whose consent is paused or withdrawn is reported as withheld rather than as an
  empty conversation, so a developer is never reviewed on messages Hephaestus was not permitted to
  read. And a query that could not be run at all is recorded as a collection error rather than as an
  empty result, which would read as an established fact about the work.

- Fixes per-workspace LLM spend being over-counted when an agent job was retried after an infrastructure failure: each retry attempt's token usage is now billed to the usage ledger exactly once, so monthly spend and budget-cap enforcement reflect real cost. Also stops a job that died without a recorded price from blocking its own terminal cleanup, and prevents deleting a model that is still bound to a workspace's practice-review or mentor purpose.
- Agent job runs now show which **model** ran them, from submission onward — the column previously showed a named agent config and had gone blank for new jobs. The non-functional "Model" filter on that table (it filtered by the retired agent config and matched nothing) is gone.

  Review → When and where no longer offers a second, competing way to bind the practice-reviews model: it reports which model reviews run on, warns when nothing can run, and links to the **AI models** page, which is the single place bindings are edited.

- Fixes login and other database operations intermittently failing. The build's
  10 MB off-heap direct-memory default sits just below the application server's
  steady I/O footprint, so once it filled, PostgreSQL could no longer allocate the
  buffer for its connection handshake and the connection pool drained. The server
  and worker now get 128 MB of direct memory, and `APP_MAX_DIRECT_MEMORY`
  overrides that if a heavy backfill ever approaches the limit.
- Adding a second AI model that points at the same provider model id now says so, instead of failing with a generic server error. The message names the id and the connection, so the fix is obvious: rename the upstream id, or edit the model that already claims it.
- Longer feedback now reads as a sentence in the Delivery list.

  A row used to print the first 320 characters of the composed note exactly as stored, which on a note
  of ordinary length is a bold heading, a file name in backticks and the opening of a code block — so
  the one line that is meant to say what the feedback is about read as markup. It now shows the
  opening words as prose and marks that there is more to read. Opening the feedback still shows the
  whole note, and a code quote inside it no longer scrolls sideways out of reach on a narrow screen.

  Two smaller fixes alongside it: the options list in a filter now announces what it is to a screen
  reader, and a list narrowed to a single row says "1 review matches your filters" rather than "match".

- The mentor now follows its own guidance when it answers you. Its briefing — how to cite an
  observation, which context to fetch, how to phrase feedback — was being dropped, so replies came back
  in the voice of a generic coding assistant.
- A mentor conversation now counts against a workspace's monthly cap while it is happening, not only once the reply is finished. A single long conversation could previously run past an exhausted cap because none of its spend had been recorded yet. Streamed replies are now metered too, and a conversation cut short by a crash is billed for what it actually used instead of being recorded as unknown. A call a mentor sandbox makes outside a conversation — before its first message, or after the reader has gone — is now refused instead of served, because nothing exists to bill it to.
- The API now states what its money actually is. Every amount and per-unit rate is marked `decimal` in the OpenAPI document, so a generated client binds it to an exact decimal type instead of a floating-point one, and the API description spells out the precision each figure carries and the rule that totals are read from the response rather than added up by the caller. Nothing on the wire changed shape, so no client needs updating.

  The euro estimate on the AI usage screens also names its source again: the disclosure now reads "at the European Central Bank reference rate published on …" rather than "at the reference rate", and the rate's publisher travels in the response instead of being assumed by the page.

- Practice review settings now name every way a review can start. The switch that read **Manual
  reviews**, described only as the `/hephaestus review` comment command, is now **Reviews somebody asks
  for** and says outright that it also governs the _Review this now_ button, backfills of past work and
  recurring checks. A workspace that had it switched off was getting none of those, with nothing on the
  screen saying so — and on GitHub, where the comment command is not published at all, the setting
  described the only thing it could not do.
- The consumer-expiry setting now takes effect on deployments that already had consumers, and no longer lengthens the lifetime of the short-lived ones. Setting it previously did nothing unless a consumer happened to be created afterwards, and where consumers were unnamed it extended how long they lingered instead of shortening it. A negative value is now rejected at startup rather than accepted.
- The containers that serve the web frontend and the maintenance page no longer write a line per
  request. Those lines recorded the URL of every page view, and a link to a person's profile page
  carries their username, so the request log was a per-request record of who looked at whom — kept for
  however long the container's log rotation happened to hold it. Turning it off restores what the
  deployment always claimed: no layer of the stack writes a per-request record. Startup problems and
  HTTP errors still appear in `docker logs`, and nothing else changes: container health checks and the
  reverse proxy never read that log.
- A review that says something is missing now holds back when it only saw part of the evidence, instead
  of reporting it anyway. Four practices make that kind of claim — merging past an unresolved review
  thread, not engaging with inline comments, closing an issue with an unmet outcome, and an untraceable
  handoff — and a partial capture of the comments or threads cannot tell "nobody did this" apart from
  "the part we did not fetch is where they did it". Those reviews are now skipped and reported as
  skipped, which is visible on the practice's evidence readiness, rather than producing an observation the
  evidence never supported.
- The two AI cost pages now use one vocabulary. The number a host grants a workspace is called
  **shared-model budget** everywhere — in the instance console's table, its row action, and the dialog
  that edits it. Previously one click path called it four different things ("Set instance cap" → "Set
  shared-model budget" → "Save budget" → "Remove cap").

  Cost figures now say **run** rather than "call" or "event", which is what they actually count: an
  un-priced review shows as "2 runs aren't counted in these totals", and the breakdown tables have a
  "Run type" and a "Runs" column.

  Other copy is clearer about what to do next:
  - When a shared-model budget is reached, the banner now says practice reviews and Mentor can keep
    running on your own models, and links straight to AI models.
  - "Bound model cannot run" is now "The review model is unavailable", with a plain reason.
  - A workspace's status in the instance table names the money stream that stopped it ("Paused ·
    shared models" / "Paused · own provider") instead of an internal cap name.

  The instance console also gained the burn-rate warning the workspace console already had: expanding
  a workspace that is past 80% of a budget now shows when this month's pace would reach it.

- Speeds up the practice pages and the mentor's review history. Checking whether each observation's evidence may be shown used to cost one database round trip per observation, so a developer with a few months of review history waited on hundreds of them; the check now covers a whole page in a single query.
- The words _observation_ and _feedback_ now hold on the screens either side of Practice reviews, not
  just inside them. Deleting a practice warns that it removes the practice and its **observations**,
  and the user and administrator guides say observation everywhere they described the same thing as a
  finding.

  The instance practice catalog no longer hides the work a practice reviews inside a "Technical
  details" disclosure. Which work it applies to, and the contract version its evidence is written
  against, are stated on the card; the three digests that answer "which exact rules produced this
  verdict" sit beside the validation verdict they belong to.

- The API reference and the Review screen now describe the tier ladder as what it is — how much
  the system may do on its own — instead of how loud it is. The API reference previously described a
  practice's tier as "how loudly the workspace runs this practice", which read as a volume control and
  left it unclear that Propose still runs the review and still records every observation.
- Fixes pages that could be dragged sideways on a narrow phone screen while a tooltip, menu, popover or preview card was open.
- Work that could not be reviewed when it arrived no longer stays queued forever. A review blocked by
  something an operator can lift — an exhausted budget, a paused workspace, a practice turned off — is
  retried on a schedule and, if the blocker never clears, is finally retired and marked as such. It
  previously kept its place in the queue indefinitely: the retry deadline could never be reached, so the
  trace showed "Queued for review" for work nothing would ever review, and each of those items re-ran the
  full review gate every hour for as long as the instance lived. Long-stuck items now also stop crowding
  out newer ones.
- Point at a practice on Practice setup or Review and a card tells you what it is for and what good looks like, without leaving the list. It opens on hover and on keyboard focus; on a touch screen the name still opens the practice itself, where the same wording is on the form. Review's list is lighter for it — a workspace with a hundred practices can be scanned rather than read — and the filter above it now shows both choices, "All" and "Set by hand", instead of a switch that only named one of them.
- User settings now make clear that the practice-feedback preference controls comments on pull or
  merge requests and Slack reminders.
- Practice reviews run again. The review agent was started without one of the helper scripts it loads, so every run failed inside the sandbox before it reached the model — the job was recorded as failed with no feedback produced.
- Turning on practice review no longer leaves the instance reporting itself as out of service. The worker that runs reviews was never given the git-checkout setting the rest of the deployment gets, so enabling reviews produced a deployment that reported `GIT_CHECKOUT_DISABLED` and reviewed nothing. The worker now reads the same setting as the application server.
- Practice reviews no longer fail on a deployment whose repository volume was created by an earlier release. The agent writes its evidence store under the git-checkout volume, and a volume created root-owned — or owned by the user id a previous image ran as — left that store unwritable, so the first review of an upgraded instance failed with a permission error instead of running. Ownership is now corrected before the application starts.
- The practice screens now say what happens rather than naming the product doing it, including the footer on every delivered review comment. Feedback held for a developer's next mentor chat reads "Prepared for conversation".

  Segmented pickers show which option is selected: the selected and hovered states were the same colour, and joined groups drew a doubled seam between every segment. The autonomy ladder reads as one control at every window size, the rendered/source switch behaves like the tabs it looks like, and the review settings no longer scroll sideways on a phone.

  Settings pages lost their nested cards in favour of plain sections, and readiness is stated once per page instead of three times.

- Public pages now explain Hephaestus in plain language: it gives developers feedback on the engineering practices they use in software projects, while Heph is the separate conversational AI mentor. Pull requests, merge requests, and issues are used as current examples rather than the boundary of the product. The landing page and documentation no longer present the optional leaderboard as the main product, claim that Hephaestus replaces a human mentor, or advertise workflows that are not available.

  The landing page now pairs a clearer value proposition with an open, responsive preview of project work, practice feedback, and a conversation with Heph. A second animated visual follows the full cycle from project work to developer choice and shows the implemented delivery options, with dedicated phone, tablet, and desktop compositions. The new visuals replace the scoreboard and unshipped pull-request conversation previously used in the hero. The README includes deterministic, theme-aware exports of the same Storybook components, with a tablet composition where the desktop loop would be too dense. Shared links also include a description and social-card metadata.

  The README distinguishes implemented delivery surfaces from the broader feedback loop and links to the release plan for remaining scope. It explains how GitHub, GitLab, Slack, and Outline contribute project context, and describes the three ways to receive feedback without tying them to specific page names. It also explains what pre-1.0 releases mean for self-hosted deployments and provides clear paths to the app, documentation, Storybook, and contribution guide. Theme-aware artwork shows the human story from project work to feedback and developer choice, with phone, tablet, and desktop compositions that remain readable at each size.

  The user guide now matches the shipped multi-workspace GitHub and GitLab setup, current Heph chat, practice-feedback delivery, optional leaderboard and leagues, and configurable Slack digest. Account settings now state clearly that turning off pull-request comments controls delivery only; reviews still run and observations remain available to workspace admins.

- When a review has more to say than one comment can hold, the suggestions that survive are now chosen by how much of your change they were actually seen in, rather than by how sure the reviewer said it felt. Previously every observation carried a self-reported confidence score, and that score decided which suggestions made the cut and which strength got acknowledged. Measured across 580 real observations it never once dropped below 90% and was a flat 100% more than half the time — so it was deciding those cuts on noise. It is gone.

  Observations are now ordered by severity first, then by how many distinct places in the change the observation is quoted at: a habit running through four files leads a one-off, and problems always precede strengths. The order is stable, so re-reviewing the same work reproduces the same list rather than shuffling it.

  The review detail page no longer shows a confidence percentage, because there was never a real measurement behind it. The unmeasured confidence field and previously stored values are removed rather than retained as a misleading signal.

- A pull request whose diff could not be read is no longer reviewed as though the code were fine. The
  failure was swallowed and the review went ahead with nothing to examine, so it could report observations
  about changes it had never seen. The practices that need the diff are now skipped and the review says
  so.
- Removes the retired agent-runtimes screen and its named-agent-config editor from the admin UI. Workspace AI setup lives on the single **AI models** page, where each purpose (practice reviews, mentor) is bound to a model directly.
- Turning off a workspace's mentor now prevents new Slack mentor turns and reminders and stops new suggested prompts from being added.
- Fixes dialogs being unusable on small screens. A dialog taller than the window had no height limit, so it hung off both edges with its title and its save button unreachable — on a 320px-wide phone the AI model form rendered 300px above the top of the screen. Dialogs now fit the window and scroll inside themselves, keeping the header, footer and close button in place. The job details panel also opened at 240px wide on a phone instead of filling the screen, and confirmation dialogs left no margin at all at 320px.

  The AI usage and job screens now reflow properly down to 320px, and at 200% text zoom: wide tables scroll inside a bordered area instead of dragging the whole page sideways, and the instance usage table's expanded detail no longer opens a second horizontal scrollbar inside the first.

- The Review page now says what each practice is. Every row names the kind of work it reviews, so deciding how far its reviews go on their own no longer means recognising a practice by its name alone. The tier controls for areas and practices line up in one column instead of starting at a different place on every row, and on a phone the Off/Propose/Deliver choices are readable again — they were being squeezed down to a single letter each.
- Practice-review settings now reach the container that acts on them. Whether a review posts a progress note, whether it reacts to the comment that asked for it, and whether it may deliver on already-merged work are all decided while a review runs — in the worker, which was never given those values, so setting them changed nothing. The same is true of the guardrails that bound a review of past work and the timings that decide when an unsettled review opportunity is retried or given up on.

  **Operators:** no action. Every setting keeps the value it effectively had, since the worker was falling back to the built-in default. If you had set one of these expecting it to take effect, it will now do so — check `docker/.env.example` for the full list and the defaults.

- The reviews list now shows what each review produced as aligned columns of counts, including the zeroes, so the same number sits in the same place on every row and two reviews can be compared at a glance. Previously the counts were written as a sentence with the zeroes left out, which moved every figure and reflowed while a running review refreshed.
- Filter the practice reviews list by when a review was requested. The list shows that date on every row but offered no way to narrow by it, so answering "what did we review last week?" meant paging through everything. A date range now sits beside the status filter, it combines with the status rather than replacing it, and the range travels in the link — so a filtered list can be bookmarked, shared, and returned to from a review's details. This matches the observations and delivered-feedback lists, which already took a date range.
- Fixes a review that finished normally and then produced none of the feedback written for the
  developer themselves. Composing that feedback was skipped whenever the review had been told partway
  through to start writing down what it had found — ordinary on any review of real size, so at any
  normal time allowance it meant almost every review — and skipped again whenever a review used its
  full allowance, because time was still being held back for a retry that could no longer happen.
  Composing now goes ahead whenever a review genuinely finished with enough time left to write, and a
  review that broke off mid-run still keeps its retry allowance.
- Workspaces created after startup now receive the default practice catalog without requiring a server
  restart.
- Practice reviews recover on their own when the host reclaims the agent image. The image is only referenced while a review runs, so a host that prunes unused images removes it between reviews — and because it was fetched once at startup, every later review failed to start its container and retried into the same failure. The image is now re-established before each run.
- Fixes agent sandboxes failing to start on shared hosts with many processes owned by the container user.
- Fixes the segmented filter and view controls across the admin console so screen readers announce them correctly, and gives the practice-catalog switches and checkboxes a name that is the label alone rather than the label run together with the sentence explaining it.
- Setting a single practice's review tier works again. Turning one practice up or down from the
  practices screen failed with a conflict error every time, while the same change made at the area or
  workspace level went through — so the only way to quiet one practice was to quiet its whole area.
- Silent Mode no longer holds back the feedback a developer reads inside Hephaestus. Silencing an
  instance is meant to stop Hephaestus writing anywhere outside it — comments on merge requests,
  messages in chat. It was also stopping the private, longer-term feedback on a developer's own
  practice pages, which never leaves the instance at all. A recovery pass picked those up within the
  hour, so they arrived late rather than never; they now arrive with the review that produced them.
  What Silent Mode stops is unchanged: nothing is posted on the work, and nothing is said in chat.
- Silent Mode now marks the piece of coaching it actually stopped. When an instance is silenced, feedback prepared for a mentor turn is recorded as withheld by Silent Mode — but only for an observation the turn was allowed to raise in the first place. Feedback about work whose evidence is no longer readable, or whose practice has been re-configured since the review ran, stays prepared instead of being retired under a reason that was never the one that stopped it, and it can still be raised once it is readable again.
- Fixes practice dashboards reporting different numbers each time the same page is reloaded, and —
  where two workspaces review the same pull request or issue — reporting nothing at all for that piece
  of work. Both came from how the most recent review run was picked: the choice was not settled between
  two runs recorded at the same instant, and it was not confined to the workspace being looked at, so a
  run belonging to another workspace could win and drop that work out of every count on the page.
- Stale integration timestamps now include a text label instead of relying on color alone.
- The mentor now composes each coaching turn from structured notes and the live conversation instead of reading out a question prepared earlier. A practice review supplies the situation, the capability to develop, an evidence summary, and a signal that can be observed in the current conversation. The mentor can ask, explain, or wait based on the conversation, and it receives the authorized observation evidence needed to verify and adapt those notes.

  Malformed or oversized briefs are rejected rather than truncated or interpreted through a retired compatibility shape.

- The AI usage and AI models screens now say each thing once. Page subtitles that repeated the page title are gone, field hints that restated their own label are gone, and the explanation of the two separate budgets — the one your host funds and the one you fund — appears once per screen instead of four times. The pause banners on both screens now come from one place, so they can no longer disagree about how to resume; "Add a price in AI models to resume" and "Add a price on this page to resume" were the same pause described two different ways. Pause messages in the mentor chat and in run logs are shorter and no longer mention budgets a student has no way to act on.
- Page controls on the achievements, users and sync-jobs tables are now real buttons, so they can be reached with a keyboard and a screen reader announces the first and last page correctly. Previously they looked greyed out but still took focus and claimed to be available.

  Resetting a league now refreshes the leaderboard on screen instead of leaving the old standings until a reload.

- Practice authoring no longer hides short lists of choices behind dropdowns. The kind of work a
  practice reviews is chosen from radio buttons that show every option and what each one means, and an
  evidence source's role is a radio group showing required, optional context and not used together.
  Whether a review may say something is _missing_ from a source is a checkbox beside it. Those
  controls now sit at the leading edge of their label rather than at the far right of the row.

  A claim a source cannot establish is no longer offered at all, rather than appearing as an option
  that cannot be selected: a source that can never be captured in full loses the checkbox rather than
  showing a greyed-out one.

- Practice reviews can now read the change they are reviewing. The role that runs a review had no GitHub credentials, so it could not fetch the commit the review was pinned to; every review finished as "insufficient evidence" without ever asking a model. The SCM credentials and the local-checkout setting are now shared by both application roles, so a value the operator sets reaches whichever role needs it.
- Fixes practice reviews and mentor replies never arriving on deployments that run the background
  worker as its own container with the Slack integration switched on. The worker never finished
  starting and was restarted over and over, so nothing picked the queued work up, and the people
  waiting on a review or a reply saw no error — only silence. Slack channel syncing was, and remains,
  the application server's job. Deployments that run everything in one container, or that leave Slack
  switched off, were never affected.

## 0.73.2

### Patch Changes

- Fixes a release deploy that never started: the signature check on the pinned agent image rejected every
  valid release, so the application server stayed down.

---

Newest first. Entries are authored as [changesets](https://github.com/changesets/changesets) in each PR
and assembled on release — see the
[release management guide](https://ls1intum.github.io/Hephaestus/contributor/release-management).
Releases up to and including [v0.73.1](https://github.com/ls1intum/Hephaestus/releases/tag/v0.73.1)
predate this file; see [GitHub Releases](https://github.com/ls1intum/Hephaestus/releases) for their notes.
