import preview from "#.storybook/preview";
import { Spinner } from "@/integrations/gitlab/components/Spinner";

const spinnerExample = () => <Spinner label="Checking merge request" />;

// Indicate that work has started.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => spinnerExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => spinnerExample(),
});
