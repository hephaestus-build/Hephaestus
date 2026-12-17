/**
 * Supplies the maintainer and folder-owner exceptions to GitHub's native review requirement.
 * Policy: docs/contributor/ci-cd.mdx#merge-policy.
 * Only the default branch's copy runs, from pull-request-policy.yml on workflow_run; no pull-request code is executed.
 */

import { asArray, asRecord, asString } from "./lib/json.ts";

type ApiMethod<T> = (params: Record<string, unknown>) => Promise<{ data: T }>;

export interface Review {
	readonly id: number;
	readonly node_id: string;
	readonly state: string;
	readonly commit_id: string;
	readonly body?: string | null;
	readonly user: { readonly login: string } | null;
}

export interface PullRequest {
	readonly number: number;
	readonly changed_files: number;
	readonly head: { readonly sha: string; readonly repo: { readonly full_name: string } | null };
	readonly base: {
		readonly ref: string;
		readonly repo: { readonly full_name: string; readonly default_branch: string };
	};
	readonly user: { readonly login: string };
}

export interface ChangedFile {
	readonly filename: string;
	readonly previous_filename?: string;
}

export interface CreateReviewRequest {
	readonly owner: string;
	readonly repo: string;
	readonly pull_number: number;
	readonly commit_id: string;
	readonly event: string;
	readonly body: string;
}

export interface GitHubApi {
	readonly graphql: (query: string, variables: Record<string, unknown>) => Promise<unknown>;
	readonly paginate: <T>(endpoint: ApiMethod<T[]>, params: Record<string, unknown>) => Promise<T[]>;
	readonly rest: {
		readonly pulls: {
			readonly get: ApiMethod<PullRequest>;
			readonly listFiles: ApiMethod<ChangedFile[]>;
			readonly listReviews: ApiMethod<Review[]>;
			readonly createReview: (
				params: CreateReviewRequest,
			) => Promise<{ data: { readonly id: number } }>;
		};
	};
}

export interface ActionsContext {
	readonly eventName: string;
	readonly repo: { readonly owner: string; readonly repo: string };
	readonly payload: {
		readonly pull_request?: { readonly number: number };
	};
}

export interface ActionsCore {
	readonly info: (message: string) => void;
	readonly warning: (message: string) => void;
	readonly setFailed: (message: string) => void;
}

export interface EnforceInput {
	readonly github: GitHubApi;
	readonly context: ActionsContext;
	readonly core: ActionsCore;
	/** The default branch's `.github/CODEOWNERS`, the one record of who owns which folder. */
	readonly codeowners: string;
}

// Match the author as well as this marker: anyone can copy a review body.
export const APPROVAL_MARKER = "<!-- review-policy: maintainer auto-approval -->";

/** Review states that replace a reviewer's previous position. `COMMENTED` leaves it standing. */
const DECISIVE_STATES = new Set(["APPROVED", "CHANGES_REQUESTED", "DISMISSED"]);

const shortSha = (sha: string): string => sha.slice(0, 7);

export const parseMaintainers = (raw: string | undefined): Set<string> =>
	new Set(
		(raw ?? "")
			.split(",")
			.map((login) => login.trim().toLowerCase())
			.filter(Boolean),
	);

/** `login` is what GitHub resolves a commit's primary author to, if anything. */
export const isForeignAuthor = (
	login: string | undefined,
	expected: string,
	maintainers: ReadonlySet<string>,
): boolean => {
	const resolved = login?.toLowerCase();
	return (
		resolved === undefined || (resolved !== expected.toLowerCase() && !maintainers.has(resolved))
	);
};

// What decides review or CI, what an install or `vp run` executes from a workspace package, and what a
// Gradle wrapper makes CI download and run keep a maintainer's review, whoever owns the folder around
// it. Case is ignored: macOS reads `.Claude` as `.claude`.
const MAINTAINER_ONLY =
	/(?:^|\/)(?:(?:\.github|\.claude|gradle\/wrapper)(?:\/|$)|(?:CODEOWNERS|package\.json|pnpm-lock\.yaml|pnpm-workspace\.yaml|\.npmrc|\.pnpmfile\.[cm]?js|binding\.gyp|vite\.config\.[cm]?[jt]s|gradlew(?:\.bat)?)$)/iu;

const parseCodeowners = (codeowners: string) =>
	codeowners
		.split("\n")
		.map((line) => line.replace(/(?:^|\s)#.*$/u, "").trim())
		.filter(Boolean)
		.map((line) => {
			const [pattern = "", ...owners] = line.split(/\s+/u);
			return {
				pattern,
				// People only: a team is `@org/team`, and nobody authors a pull request as one.
				logins: owners
					.filter((owner) => owner.startsWith("@") && !owner.includes("/"))
					.map((owner) => owner.slice(1).toLowerCase()),
			};
		});

/** Reads `*` and literal paths from the root. Any other pattern throws, so it grants nothing. */
const matchesPattern = (pattern: string, path: string): boolean => {
	if (pattern === "*") {
		return true;
	}
	const anchored = pattern.replace(/^\//u, "");
	// Without a slash before its end, a CODEOWNERS pattern matches at any depth.
	const fromRoot = pattern.startsWith("/") || anchored.slice(0, -1).includes("/");
	if (!fromRoot || /[*?[\]!\\]/u.test(anchored)) {
		throw new Error(`CODEOWNERS pattern ${pattern} is not one that the review policy reads`);
	}
	return anchored.endsWith("/")
		? path.startsWith(anchored)
		: path === anchored || path.startsWith(`${anchored}/`);
};

/**
 * The people CODEOWNERS names for a path. As on GitHub, the last matching line decides. A line that
 * names no person also matches in another case: macOS reads `ios/CI` as `ios/ci`.
 */
export const ownersOf = (codeowners: string, path: string): readonly string[] =>
	parseCodeowners(codeowners)
		// Every line is read before one is chosen, so an unreadable pattern cannot go unnoticed.
		.map(({ pattern, logins }) => ({
			logins,
			matches:
				logins.length === 0
					? matchesPattern(pattern.toLowerCase(), path.toLowerCase())
					: matchesPattern(pattern, path),
		}))
		.toReversed()
		.find(({ matches }) => matches)?.logins ?? [];

export interface OwnerChange {
	readonly pull: PullRequest;
	readonly files: readonly ChangedFile[];
	readonly commitAuthors: readonly (string | undefined)[];
}

/** Why a folder owner's change needs a person's review, or `null` when it does not. */
export const ownerRefusal = (
	{ pull, files, commitAuthors }: OwnerChange,
	codeowners: string,
	maintainers: ReadonlySet<string>,
): string | null => {
	const author = pull.user.login;
	if (pull.base.ref !== pull.base.repo.default_branch) {
		return "This pull request does not target the default branch";
	}
	// Somebody outside the repository can push to a fork's branch under any commit author.
	if (pull.head.repo?.full_name !== pull.base.repo.full_name) {
		return "This pull request comes from a fork";
	}
	// GitHub lists at most 3000 files. A file it leaves out could be anybody's.
	if (files.length === 0 || files.length !== pull.changed_files) {
		return "GitHub did not list every changed file";
	}
	// A rename leaves one path and arrives at another, and the author must own both.
	const paths = files.flatMap(({ filename, previous_filename }) =>
		previous_filename === undefined ? [filename] : [filename, previous_filename],
	);
	const outside = paths.find(
		(path) =>
			MAINTAINER_ONLY.test(path) || !ownersOf(codeowners, path).includes(author.toLowerCase()),
	);
	if (outside !== undefined) {
		return `@${author} does not own ${outside}`;
	}
	return commitAuthors.length === 0 ||
		commitAuthors.some((login) => isForeignAuthor(login, author, maintainers))
		? `A commit's primary author is neither @${author} nor a maintainer`
		: null;
};

const decisiveBotReviews = (reviews: readonly Review[]): Review[] =>
	reviews
		.filter(
			(entry) => entry.user?.login === "github-actions[bot]" && DECISIVE_STATES.has(entry.state),
		)
		.toSorted((left, right) => left.id - right.id);

const ourReviews = (reviews: readonly Review[]): Review[] =>
	decisiveBotReviews(reviews).filter((entry) => (entry.body ?? "").includes(APPROVAL_MARKER));

export const approvalStands = (reviews: readonly Review[], headSha: string): boolean => {
	// A synchronize event can arrive before GitHub dismisses the old review.
	const latest = decisiveBotReviews(reviews).at(-1);
	return (
		latest !== undefined &&
		(latest.body ?? "").includes(APPROVAL_MARKER) &&
		latest.state === "APPROVED" &&
		latest.commit_id === headSha
	);
};

const minimizeReview = `mutation MinimizeReview($subjectId: ID!) {
	minimizeComment(input: { subjectId: $subjectId, classifier: OUTDATED }) {
		minimizedComment {
			isMinimized
		}
	}
}`;

const minimizeSupersededApprovals = async (
	github: GitHubApi,
	reviews: readonly Review[],
	core: ActionsCore,
): Promise<void> => {
	for (const review of reviews) {
		try {
			await github.graphql(minimizeReview, { subjectId: review.node_id });
		} catch (error) {
			const reason = error instanceof Error ? error.message : String(error);
			core.warning(`Could not minimize superseded automatic approval ${review.id}: ${reason}`);
		}
	}
};

export type DecisionKind = "approve" | "standing" | "skip";

export interface Decision {
	readonly kind: DecisionKind;
	readonly reason: string;
}

type ReviewDecision = "APPROVED" | "CHANGES_REQUESTED" | "REVIEW_REQUIRED" | null;

export interface DecisionInput {
	readonly reviewDecision: ReviewDecision;
	readonly author: string;
	readonly headSha: string;
	readonly maintainers: ReadonlySet<string>;
	readonly reviews: readonly Review[];
	/** Set for a folder owner: what `ownerRefusal` says about their change. */
	readonly ownerRefusal?: string | null;
}

export const decide = (input: DecisionInput): Decision => {
	const maintainer = input.maintainers.has(input.author.toLowerCase());
	if (!maintainer && input.ownerRefusal !== null) {
		const why = input.ownerRefusal ?? `@${input.author} is not listed in REVIEW_POLICY_MAINTAINERS`;
		return {
			kind: "skip",
			reason: `${why}, so this pull request needs an approval from someone with write access.`,
		};
	}

	if (input.reviewDecision !== "REVIEW_REQUIRED" && approvalStands(input.reviews, input.headSha)) {
		return {
			kind: "standing",
			reason: `This pull request is already approved for ${shortSha(input.headSha)}.`,
		};
	}

	const basis = maintainer
		? "is listed in REVIEW_POLICY_MAINTAINERS"
		: "owns every changed file in CODEOWNERS";
	return {
		kind: "approve",
		reason: `@${input.author} ${basis}, so ${shortSha(input.headSha)} qualifies for automatic approval.`,
	};
};

export const approvalBody = (
	author: string,
	basis: "maintainer" | "owner" = "maintainer",
): string =>
	[
		APPROVAL_MARKER,
		`Approved automatically: @${author} ${
			basis === "maintainer"
				? "is listed in the `REVIEW_POLICY_MAINTAINERS` repository variable"
				: "owns every changed file in `.github/CODEOWNERS`"
		}, which the repository treats as satisfying the review requirement. See the [review policy](https://docs.hephaestus.build/contributor/ci-cd#merge-policy).`,
	].join("\n");

/** Each commit's primary author, or `null` when the head is no longer `headSha`. */
const readCommitAuthors = async (
	github: GitHubApi,
	repo: ActionsContext["repo"],
	number: number,
	headSha: string,
): Promise<(string | undefined)[] | null> => {
	const query = `query($owner:String!,$repo:String!,$number:Int!,$after:String){
		repository(owner:$owner,name:$repo) { pullRequest(number:$number) { headRefOid
			commits(first:100,after:$after) { pageInfo { hasNextPage endCursor }
				nodes { commit { authors(first:1) { nodes { user { login } } } } } } } }
	}`;
	const authors: (string | undefined)[] = [];
	let after: string | null = null;
	do {
		const response = asRecord(
			await github.graphql(query, { ...repo, number, after }),
			"commit response",
		);
		const pull = asRecord(asRecord(response.repository, "repository").pullRequest, "pull request");
		if (asString(pull.headRefOid, "commit head") !== headSha) {
			return null;
		}
		const commits = asRecord(pull.commits, "commits");
		for (const node of asArray(commits.nodes, "commit nodes")) {
			const commit = asRecord(asRecord(node, "commit node").commit, "commit");
			const [primary] = asArray(asRecord(commit.authors, "authors").nodes, "author nodes");
			const user = primary === undefined ? null : asRecord(primary, "author").user;
			authors.push(user === null ? undefined : asString(asRecord(user, "user").login, "login"));
		}
		const page = asRecord(commits.pageInfo, "page info");
		after = page.hasNextPage === true ? asString(page.endCursor, "end cursor") : null;
	} while (after !== null);
	return authors;
};

// Re-read the head: queued events may describe a commit that has already been replaced.
export const enforce = async ({
	github,
	context,
	core,
	codeowners,
}: EnforceInput): Promise<void> => {
	const eventPullRequest = context.payload.pull_request;
	if (!eventPullRequest) {
		core.setFailed(`A ${context.eventName} event carried no pull request to evaluate.`);
		return;
	}

	try {
		const { data: pull } = await github.rest.pulls.get({
			...context.repo,
			pull_number: eventPullRequest.number,
		});

		const maintainers = parseMaintainers(process.env.MAINTAINERS);
		if (maintainers.size === 0) {
			core.warning(
				"REVIEW_POLICY_MAINTAINERS is empty or unset, so no pull request is auto-approved. " +
					"Every pull request now needs an approval from someone with write access.",
			);
		}

		const reviews = await github.paginate(github.rest.pulls.listReviews, {
			...context.repo,
			pull_number: pull.number,
			per_page: 100,
		});

		// A stack can apply main's rules without dismissing an earlier review or moving the head.
		// GitHub owns whether that review satisfies the current requirements.
		const response = asRecord(
			await github.graphql(
				`query($owner:String!,$repo:String!,$number:Int!) {
			repository(owner:$owner,name:$repo) { pullRequest(number:$number) { headRefOid reviewDecision } }
		}`,
				{ ...context.repo, number: pull.number },
			),
			"review response",
		);
		const current = asRecord(
			asRecord(response.repository, "repository").pullRequest,
			"pull request",
		);
		if (asString(current.headRefOid, "review head") !== pull.head.sha) {
			core.info("The pull request head changed during review evaluation; a newer run decides.");
			return;
		}
		const { reviewDecision } = current;
		if (
			reviewDecision !== null &&
			reviewDecision !== "APPROVED" &&
			reviewDecision !== "CHANGES_REQUESTED" &&
			reviewDecision !== "REVIEW_REQUIRED"
		) {
			throw new Error("Unknown native review decision");
		}
		const author = pull.user.login.toLowerCase();
		let refusal: string | null | undefined;
		// An empty allow-list approves nobody, folder owners included.
		if (
			maintainers.size > 0 &&
			!maintainers.has(author) &&
			parseCodeowners(codeowners).some(({ logins }) => logins.includes(author))
		) {
			const files = await github.paginate(github.rest.pulls.listFiles, {
				...context.repo,
				pull_number: pull.number,
				per_page: 100,
			});
			// Read after the files: it confirms that the head they belong to is still this one.
			const commitAuthors = await readCommitAuthors(
				github,
				context.repo,
				pull.number,
				pull.head.sha,
			);
			if (commitAuthors === null) {
				core.info("The pull request head changed during review evaluation; a newer run decides.");
				return;
			}
			refusal = ownerRefusal({ pull, files, commitAuthors }, codeowners, maintainers);
		}

		const decision = decide({
			reviewDecision,
			author: pull.user.login,
			headSha: pull.head.sha,
			maintainers,
			reviews,
			ownerRefusal: refusal,
		});
		core.info(decision.reason);
		if (decision.kind === "skip") {
			return;
		}
		if (decision.kind === "standing") {
			await minimizeSupersededApprovals(github, ourReviews(reviews).slice(0, -1), core);
			return;
		}

		// Pin the approval to the evaluated head even if a push races this request.
		await github.rest.pulls.createReview({
			...context.repo,
			pull_number: pull.number,
			commit_id: pull.head.sha,
			event: "APPROVE",
			body: approvalBody(pull.user.login, maintainers.has(author) ? "maintainer" : "owner"),
		});
		await minimizeSupersededApprovals(github, ourReviews(reviews), core);
		core.info(`Approved ${shortSha(pull.head.sha)} on pull request #${pull.number}.`);
	} catch (error) {
		const reason = error instanceof Error ? error.message : String(error);
		core.setFailed(`The review policy could not be applied: ${reason}`);
	}
};
