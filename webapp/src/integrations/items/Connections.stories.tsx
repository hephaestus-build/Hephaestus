import { useState } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemGroup } from "@/components/ui/item";
import { accounts, sources, rows, connections } from "@/stories/integrations/examples";
import { ConnectionCard } from "./ConnectionCard";
import { ItemReference, ItemScope } from "./ItemReference";
import { refKey } from "./ladder";
import { SourceChoice } from "./SourceChoice";
import { WorkEmpty } from "./WorkEmpty";

const meta = preview.meta({
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"A person can have two accounts. Two servers can have the same provider. Select each connection independently.",
			},
		},
	},
});

export const OnePersonTwoAccounts = meta.story({
	render: () => (
		<section className="grid gap-4">
			<h2 className="font-semibold">Accounts for Ari Rowan</h2>
			{accounts.map((identity) => (
				<ItemReference key={refKey(identity)} to={identity} level="placed" />
			))}
		</section>
	),
});

export const ConnectionCards = meta.story({
	render: () => (
		<div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
			{connections.map((connection) => (
				<ConnectionCard connection={connection} key={connection.connectionId ?? connection.kind} />
			))}
		</div>
	),
});

function Filter() {
	const [selected, setSelected] = useState<string[]>([]);
	const visible = rows.filter(
		({ origin }) => selected.length === 0 || selected.includes(origin.sourceKey),
	);
	return (
		<div className="mx-auto grid max-w-5xl items-start gap-6 md:grid-cols-[15rem_1fr]">
			<fieldset className="min-w-0">
				<legend className="mb-1 text-sm font-medium">Sources</legend>
				{sources.map((source) => {
					const id = source.sourceKey;
					return (
						<SourceChoice
							key={id}
							source={source}
							checked={selected.includes(id)}
							onCheckedChange={(checked) =>
								setSelected((current) =>
									checked ? [...current, id] : current.filter((value) => value !== id),
								)
							}
						/>
					);
				})}
			</fieldset>
			<div className="min-w-0">
				<h2 className="font-semibold">Work</h2>
				{visible.length === 0 ? (
					<WorkEmpty result={{ type: "filtered", clear: () => setSelected([]) }} />
				) : (
					<ItemScope items={rows}>
						<ItemGroup render={<ul className="divide-y" />} className="gap-0">
							{visible.map((work) => (
								<li className="py-2" key={refKey(work)}>
									<ItemReference to={work} level="rich" />
								</li>
							))}
						</ItemGroup>
					</ItemScope>
				)}
			</div>
		</div>
	);
}

export const FilterBySource = meta.story({
	render: () => <Filter />,
	play: async ({ canvas, userEvent }) => {
		const research = canvas.getByRole("checkbox", { name: /research.example.org/u });
		await userEvent.click(research);
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		canvas.getByRole("link", { name: /Let guests save a route/u });
		await userEvent.click(research);
		await userEvent.click(canvas.getByRole("checkbox", { name: /Quillroom/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(canvas.getAllByRole("listitem")).toHaveLength(10);
	},
});
