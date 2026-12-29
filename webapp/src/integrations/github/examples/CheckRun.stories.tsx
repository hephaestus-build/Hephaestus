import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { adapter } from "@/integrations/github/integration";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the result of a specific required or optional check. */
export const Default = meta.story({ render: () => <Sample ids={[25]} /> });
export const Expected = meta.story({ render: () => <Sample ids={[316, 142]} /> });
export const States = meta.story({
	render: () => <Sample ids={[77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 90]} />,
});
export const Suite = meta.story({
	render: () => <Sample ids={[38, 91]} />,
	play: async () => {
		await expect(adapter.state("scm.check_run", "STARTUP_FAILURE")).toBeUndefined();
		await expect(adapter.state("scm.check_suite", "STARTUP_FAILURE")?.label).toBe(
			"Startup failure",
		);
		await expect(adapter.state("scm.check_run", "EXPECTED")?.label).toBe("Expected");
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[25]} register="compact" />,
});
