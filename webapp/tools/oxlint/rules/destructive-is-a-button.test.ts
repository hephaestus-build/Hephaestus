import { ruleTester } from "../rule-tester.ts";
import { destructiveIsAButton } from "./destructive-is-a-button.ts";

ruleTester.run("destructive-is-a-button", destructiveIsAButton, {
	valid: [
		'<Link className={buttonVariants({ variant: "outline" })} to="/" />',
		'<a className={buttonVariants({ variant: "ghost", size: "sm" })} href="/" />',
		'<Link className={buttonVariants()} to="/" />',
		'<Button variant="destructive" data-agent-confirm="Deletes this group.">Delete</Button>',
		// A variant from a variable names whatever it holds, which is unreadable here.
		'<a className={buttonVariants({ variant })} href="/" />',
		'const other = cardVariants({ variant: "destructive" });',
	],
	invalid: [
		{
			code: '<Link className={buttonVariants({ variant: "destructive" })} to="/" />',
			errors: [{ messageId: "notAButton", line: 1, column: 35 }],
		},
		{
			code: '<Link className={buttonVariants({ variant: "destructive-outline" })} to="/" />',
			errors: [{ messageId: "notAButton" }],
		},
		{
			code: '<a className={buttonVariants({ variant: danger ? "destructive" : "outline" })} href="/" />',
			errors: [{ messageId: "notAButton" }],
		},
		{
			code: '<a className={buttonVariants({ size: "sm", variant: (danger && "destructive") || "ghost" })} href="/" />',
			errors: [{ messageId: "notAButton" }],
		},
	],
});
