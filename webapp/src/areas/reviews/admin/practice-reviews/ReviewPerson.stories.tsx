import preview from "#.storybook/preview";
import { ReviewPerson } from "./ReviewPerson";

const meta = preview.meta({
	component: ReviewPerson,
	args: {
		prefix: "For",
		person: { accountId: "3", displayName: "Sam Lee", providerLogin: "sam", avatarUrl: null },
	},
	argTypes: { prefix: { control: "text" } },
});
/** Use the name of the person whose work the review checks. An Overview row with no visible subject omits this part. */
export const ReviewedPerson = meta.story({});
export const LoginOnly = meta.story({
	args: { person: { accountId: "3", displayName: null, providerLogin: "sam", avatarUrl: null } },
});
export const NoProfile = meta.story({ args: { person: null, prefix: undefined } });
