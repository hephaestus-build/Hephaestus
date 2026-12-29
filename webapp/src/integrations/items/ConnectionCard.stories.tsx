import preview from "#.storybook/preview";
import { beforeSetup, connections } from "@/stories/integrations/examples";
import { ConnectionCard } from "./ConnectionCard";

const meta = preview.meta({
	component: ConnectionCard,
	parameters: { layout: "padded" },
	args: {
		connection: beforeSetup,
	},
});
export const BeforeSetup = meta.story();
export const AcrossSources = meta.story({
	render: () => (
		<div className="grid items-start gap-4 sm:grid-cols-2 xl:grid-cols-3">
			{connections.map((connection) => (
				<ConnectionCard connection={connection} key={connection.connectionId ?? connection.kind} />
			))}
		</div>
	),
});
export const UnknownState = meta.story({
	args: {
		connection: { ...beforeSetup, connectionState: "UNKNOWN_STATE" },
	},
});
