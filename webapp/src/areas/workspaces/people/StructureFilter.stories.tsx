import { BuildingIcon, FolderIcon, UsersRoundIcon } from "lucide-react";
import { useState, type ComponentProps } from "react";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { StructureFilter, type FilterStructure } from "./StructureFilter";

const org = {
	key: "first",
	name: "Atlas Lab",
	icon: BuildingIcon,
	children: [{ key: "one/nested", name: "Platform", icon: UsersRoundIcon }],
} satisfies FilterStructure;

function Example(props: ComponentProps<typeof StructureFilter>) {
	const [value, setValue] = useState(props.value);
	return (
		<div className="@container/where w-full">
			<div className="grid gap-4 @3xl/where:grid-cols-[13rem_minmax(0,1fr)]">
				<StructureFilter
					{...props}
					value={value}
					onChange={(next) => {
						setValue(next);
						props.onChange(next);
					}}
				/>
			</div>
		</div>
	);
}
const meta = preview.meta({
	component: StructureFilter,
	parameters: { layout: "padded" },
	args: {
		structures: [org, { key: "second", name: "Field Studies", icon: FolderIcon }],
		onChange: fn(),
	},
	render: (props) => <Example {...props} />,
});
export const SeveralStructures = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Expand Atlas Lab" }));
		await userEvent.click(canvas.getByRole("button", { name: "Platform" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("one/nested");
		await userEvent.click(canvas.getByRole("button", { name: "All connections" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(undefined);
	},
});
export const OneStructure = meta.story({ args: { structures: [org], value: "one/nested" } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "All connections" }));
		const choices = within(await screen.findByRole("dialog"));
		await userEvent.click(choices.getByRole("button", { name: "Field Studies" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("second");
	},
});
export const LongNames = meta.story({
	args: {
		structures: [
			{
				...org,
				name: "OpenResearchInfrastructureAndSharedScientificComputing",
			},
			{
				key: "second",
				name: "Field studies of collaborative software development in teaching laboratories",
				icon: FolderIcon,
			},
		],
	},
});
