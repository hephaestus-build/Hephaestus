import { ruleTester } from "../rule-tester.ts";
import { noFlatQueryProps } from "./no-flat-query-props.ts";

const filename = "src/components/Panel.tsx";
ruleTester.run("no-flat-query-props", noFlatQueryProps, {
	valid: [
		{ filename: "src/hooks/use-query.ts", code: "type Query = {isError:boolean}" },
		...["hooks/use-query.ts", "lib/query.ts"].map((file) => ({
			filename: `src/areas/accounts/${file}`,
			code: "type Query = {isError:boolean}",
		})),
		{ filename: "src/components/ui/toggle.tsx", code: "interface Props {isPending:boolean}" },
		{
			filename,
			code: "interface Props { state: PanelState<Data>; loading: boolean; busy: boolean; pending?: boolean }",
		},
		{
			filename,
			code: "type Props = { isCurrentMonth: boolean; isAdmin: boolean; isSomethingElse: boolean; isError: string }",
		},
		{
			filename,
			code: "const props = { isLoading: query.isLoading, isPending: mutation.isPending };",
		},
		{
			filename: "src/areas/accounts/settings/AiChoiceSection.tsx",
			code: "type Props = {isError?: boolean}",
		},
	],
	invalid: [
		...[
			"isLoading",
			"isPending",
			"isDetailLoading",
			"isStatusError",
			"isResetPending",
			"isRetrying",
			"isDisconnecting",
			"saving",
		].map((name) => ({
			filename,
			code: `interface Props { readonly ${name}?: boolean }`,
			errors: [{ messageId: "flat" }],
		})),
		{
			filename: "/repo/webapp/src/areas/accounts/settings/Panel.tsx",
			code: "interface Props { isPending: boolean }",
			errors: [{ messageId: "flat" }],
		},
		{
			filename,
			code: 'type Props = { "isError": boolean } | { isSubmitting: boolean }',
			errors: [{ messageId: "flat" }, { messageId: "flat" }],
		},
		{
			filename: "src/areas/accounts/settings/AiChoiceSection.tsx",
			code: "type Props = {isError?: boolean}; type More = {isError:boolean}",
			errors: [{ messageId: "flat" }],
		},
		{
			filename: "src/areas/accounts/settings/AiChoiceSection.tsx",
			code: "type Props = {state: LoadState}",
			errors: [{ messageId: "removed" }],
		},
	],
});
