import { useEffect, useState } from "react";
import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";
import { useBoards, boardUrl, tools } from "@/stories/integrations/boards";
import { expectNoPageOverflow } from "@/stories/reflow";
import type { Board, Prefix, PieceId } from "./define-integration";

const steps = [
	[
		"2 min",
		"Compare five tools",
		"items--across-tools",
		"See how a review, a reply and a finished task differ.",
	],
	[
		"3 min",
		"Follow one reference",
		"ladder--all-levels",
		"Start with the icon. Open the preview with a pointer, a tap or the keyboard.",
	],
	[
		"3 min",
		"Read the evidence",
		"ladder--evidence",
		"Check the exact line, passage or note that supports the feedback.",
	],
	[
		"2 min",
		"Check the cutover",
		"beforeafter--twenty-places",
		"Compare twenty places where the source changes the meaning.",
	],
] as const;

const selections = {
	GH: ["GH-10", "GH-11"],
	GL: ["GL-38", "GL-210"],
	SL: ["SL-82", "SL-08"],
	OL: ["OL-08", "OL-09"],
	FG: ["FG-08", "FG-09", "FG-26"],
} satisfies Record<Prefix, PieceId[]>;

const key = "provider-library.visited";
function lastVisit() {
	let saved: string | null = null;
	try {
		saved = localStorage.getItem(key);
	} catch {
		/* A first visit also works when storage is disabled. */
	}
	return saved === null ? undefined : new Set(saved.split(","));
}

function Shelf({ board, previous }: { board: Board; previous?: ReadonlySet<string> }) {
	const Mark = board.adapter.mark;
	const additions = previous && board.pieces.filter((piece) => !previous.has(piece.id));
	const supported = board.pieces.filter(
		(piece) => piece.availability.status === "available",
	).length;
	const pending = board.pieces.filter((piece) => piece.availability.status === "needed").length;
	const examples = board.pieces.length - supported - pending;
	const kinds = selections[board.prefix]
		.map((id) => board.pieces.find((piece) => piece.id === id))
		.filter((piece) => piece !== undefined);
	return (
		<section className="flex min-w-0 flex-col gap-3 border-t py-4">
			<h2 className="flex flex-wrap items-center gap-2 text-lg font-semibold">
				<Mark size={24} aria-hidden />
				<InlineLink target="_top" href={boardUrl(board.adapter.provider)} tone="inherit">
					{board.adapter.name}
				</InlineLink>
				<span className="ms-auto text-sm font-normal text-muted-foreground tabular-nums">
					{formatNumber(board.pieces.length)}
				</span>
			</h2>
			<div className="grid min-w-0 gap-3 text-sm wrap-anywhere">
				{kinds.map((piece) => (
					<div key={piece.id} className="flex min-h-7 min-w-0 items-center" title={piece.id}>
						{piece.render("compact")}
					</div>
				))}
			</div>
			<div className="mt-auto grid gap-2 pt-2">
				<dl className="grid grid-cols-[1fr_auto] gap-x-2 gap-y-1 text-sm tabular-nums">
					<dt>Available now</dt>
					<dd>{formatNumber(supported)}</dd>
					<dt>Needs data</dt>
					<dd>{formatNumber(pending)}</dd>
					<dt>Illustrations</dt>
					<dd>{formatNumber(examples)}</dd>
				</dl>
				<InlineLink href={boardUrl(board.adapter.provider)} target="_top" tone="prose">
					Open {board.adapter.name}
				</InlineLink>
				<nav aria-label={board.adapter.name} className="flex flex-wrap gap-x-3 gap-y-1 text-sm">
					{(
						[
							["Colors", "story", "foundations-colors--default"],
							["Icons", "story", "foundations-icons--catalogue"],
							["Components", "docs", "overview--docs"],
						] as const
					).map(([label, mode, page]) => (
						<InlineLink
							key={label}
							href={`./?path=/${mode}/integrations-${board.adapter.provider.toLowerCase()}-${page}`}
							target="_top"
							tone="prose"
						>
							{label}
						</InlineLink>
					))}
				</nav>
				{additions && additions.length > 0 && (
					<details className="text-sm">
						<summary className="cursor-pointer">{formatNumber(additions.length)} new</summary>
						<ul className="grid gap-1 pt-2">
							{additions.map(({ id, label }) => (
								<li key={id}>
									<code className="text-xs">{id}</code> {label}
								</li>
							))}
						</ul>
					</details>
				)}
			</div>
		</section>
	);
}

function Overview() {
	const collections = useBoards();
	const pieces = collections.flatMap(({ board }) => board?.pieces ?? []);
	const ready = collections.every(({ board }) => board != null);
	const ids = ready ? pieces.map(({ id }) => id).join(",") : undefined;
	const [previous] = useState(lastVisit);
	const added = pieces.filter((piece) => previous?.has(piece.id) !== true).length;
	useEffect(() => {
		if (ids === undefined || document.documentElement.dataset.storyTesting !== undefined) {
			return;
		}
		try {
			localStorage.setItem(key, ids);
		} catch {
			/* The boards also work when storage is disabled. */
		}
	}, [ids]);
	return (
		<main className="mx-auto grid max-w-[94rem] grid-cols-1 gap-7 px-5 py-7 sm:px-9 sm:py-10">
			<header className="grid gap-3">
				<h1 className="text-3xl type-display sm:text-4xl">Providers</h1>
				<p className="max-w-prose text-base">
					Explore {ready && `${formatNumber(pieces.length)} `}examples in five tools. Open a board
					to compare light and dark, try a phone width or find an example by ID.
				</p>
				<p className="max-w-3xl text-sm text-muted-foreground">
					<strong>Available now</strong> means the app can read these details.{" "}
					<strong>Needs data</strong> means the tool records them but the app cannot read them yet.{" "}
					<strong>Illustrations</strong> show how a tool works.
				</p>
				{ready && previous && (
					<p className="text-sm text-muted-foreground">
						{added
							? `${formatNumber(added)} new examples since your last visit.`
							: "No new example IDs since your last visit."}
					</p>
				)}
			</header>
			<div className="grid min-w-0 grid-cols-1 gap-x-7 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-5">
				{collections.map(({ prefix, name, board }) =>
					board ? (
						<Shelf key={prefix} board={board} previous={previous} />
					) : (
						<section key={prefix} className="grid min-h-44 content-start gap-3 border-t py-4">
							<h2 className="text-lg font-semibold">
								<InlineLink target="_top" href={boardUrl(name)} tone="inherit">
									{name}
								</InlineLink>
							</h2>
							<p className="text-sm text-muted-foreground" role="status">
								{board === null ? "Preview unavailable" : "Loading examples…"}
							</p>
						</section>
					),
				)}
			</div>
			<section className="grid min-w-0 gap-4">
				<h2 className="text-xl font-semibold">Review in ten minutes</h2>
				<ol className="divide-y border-y">
					{steps.map(([time, label, story, description]) => (
						<li
							key={story}
							className="grid min-w-0 grid-cols-[3rem_minmax(0,1fr)] items-baseline gap-x-3 gap-y-1 py-3 text-sm sm:grid-cols-[4rem_14rem_minmax(0,1fr)]"
						>
							<span className="text-muted-foreground tabular-nums">{time}</span>
							<InlineLink
								href={`./?path=/story/integrations-items-${story}`}
								target="_top"
								tone="prose"
							>
								{label}
							</InlineLink>
							<span className="col-start-2 text-muted-foreground sm:col-start-3">
								{description}
							</span>
						</li>
					))}
				</ol>
				<p className="max-w-prose text-sm">
					Copy the ID below a sample to report a detail. Open <strong>Details</strong> for its
					source and the field the server supplies or still needs. Illustrations use invented data.
				</p>
			</section>
		</main>
	);
}
const meta = preview.meta({ parameters: { layout: "fullscreen" }, tags: ["!autodocs"] });
export const StartHere = meta.story({
	name: "Overview",
	render: () => <Overview />,
	play: async ({ canvas }) => {
		await waitFor(
			async () =>
				expect(canvas.getAllByRole("link", { name: /^Open /u })).toHaveLength(tools.length),
			{ timeout: 15_000 },
		);
		const collections = await Promise.all(tools.map(async (tool) => tool.load()));
		const pieces = collections.flatMap(({ board }) => board.pieces);
		await expect(new Set(pieces.map((piece) => piece.id)).size).toBe(pieces.length);
		await expectNoPageOverflow();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "phone390" } },
	render: () => <Overview />,
	play: async () => {
		await expectNoPageOverflow();
	},
});
