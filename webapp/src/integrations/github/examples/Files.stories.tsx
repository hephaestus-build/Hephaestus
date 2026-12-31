import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubFiles } from "@/integrations/github/items/repository/Repository";

const filesExample = (r: Register) => (
	<GitHubFiles
		register={r}
		files={[
			{ kind: "directory", depth: 0, name: "src" },
			{ kind: "file", depth: 1, name: "service-day.ts", change: "Modified", viewed: true },
			{ kind: "directory", depth: 0, name: "test" },
			{ kind: "file", depth: 1, name: "overnight.ts", change: "Added" },
			{ kind: "file", depth: 1, name: "stops.ts → piers.ts", change: "Renamed" },
			{ kind: "file", depth: 0, name: "test-data.csv", change: "Removed" },
		]}
	/>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Locate the files that changed and see which were viewed. */
export const Default = meta.story({ render: () => filesExample("native") });
export const RepositoryFile = meta.story({
	render: () => <GitHubFiles files={[{ kind: "file", name: "src/service-day.ts", depth: 0 }]} />,
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => filesExample("compact"),
});
