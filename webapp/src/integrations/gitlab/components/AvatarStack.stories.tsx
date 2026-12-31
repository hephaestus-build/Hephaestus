import preview from "#.storybook/preview";
import { AvatarStack } from "@/integrations/gitlab/components/AvatarStack";
import * as x from "@/integrations/gitlab/foundations/fixtures";

const avatarStackExample = () => (
	<AvatarStack actors={[x.nia, x.remy, x.sol, x.bot]} label="Participants" />
);

// Show participants when the full list takes too much space.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => avatarStackExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => avatarStackExample(),
});
