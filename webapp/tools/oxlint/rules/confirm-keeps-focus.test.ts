import { ruleTester } from "../rule-tester.ts";
import { confirmKeepsFocus } from "./confirm-keeps-focus.ts";

ruleTester.run("confirm-keeps-focus", confirmKeepsFocus, {
	valid: [
		"const a = <AlertDialogAction pending={isPending}>Delete</AlertDialogAction>;",
		// A reason the admin can fix stays `disabled`.
		"const b = <AlertDialogAction disabled={!confirmed || !available}>Delete</AlertDialogAction>;",
		// With `pending` passed, the button stays focusable even when `disabled` also names it.
		"const c = <AlertDialogAction pending={pending} disabled={pending || current === undefined}>Unset</AlertDialogAction>;",
		// Any other button is out of scope.
		"const d = <Button disabled={isPending}>Save</Button>;",
		"const e = <AlertDialogAction disabled>Delete</AlertDialogAction>;",
	],
	invalid: [
		{
			code: "const f = <AlertDialogAction disabled={isPending}>Delete</AlertDialogAction>;",
			errors: [{ messageId: "disabledWhilePending", line: 1, column: 30 }],
		},
		{
			code: "const g = <AlertDialogAction disabled={catalog.deleteGroup.isPending}>Delete</AlertDialogAction>;",
			errors: [{ messageId: "disabledWhilePending" }],
		},
		{
			code: "const h = <AlertDialogAction disabled={submitting || user === null}>Remove</AlertDialogAction>;",
			errors: [{ messageId: "disabledWhilePending" }],
		},
		{
			code: "const i = <AlertDialogAction disabled={!ready || isDisconnecting}>Disconnect</AlertDialogAction>;",
			errors: [{ messageId: "disabledWhilePending" }],
		},
	],
});
