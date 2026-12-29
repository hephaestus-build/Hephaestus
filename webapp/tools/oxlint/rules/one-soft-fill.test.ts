import { ruleTester } from "../rule-tester.ts";
import { oneSoftFill } from "./one-soft-fill.ts";

ruleTester.run("one-soft-fill", oneSoftFill, {
	valid: [
		{ code: 'const a = "bg-muted hover:bg-muted/50 bg-accent/50";' },
		{ code: 'const a = "bg-muted-foreground/40 bg-primary/10";' },
	],
	invalid: [
		{ code: 'const a = "p-4 bg-muted/40";', errors: [{ messageId: "otherStep" }] },
		{ code: "const a = `hover:bg-accent/[0.3]`;", errors: [{ messageId: "otherStep" }] },
		{ code: '<div className="bg-muted/5" />', errors: [{ messageId: "otherStep" }] },
	],
});
