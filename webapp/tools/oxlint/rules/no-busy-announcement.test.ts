import { ruleTester } from "../rule-tester.ts";
import { noBusyAnnouncement } from "./no-busy-announcement.ts";

ruleTester.run("no-busy-announcement", noBusyAnnouncement, {
	valid: [
		'<LoadingRegion label="Loading files…"><Skeleton /></LoadingRegion>',
		'<div aria-busy={refreshing}><span className="sr-only">Total</span></div>',
		'<div aria-busy="true"><span className="sr-only">Summary</span><Skeleton /></div>',
		'<div aria-busy="false"><p role="status">Saved</p></div>',
	],
	invalid: [
		{
			code: '<div aria-busy="true"><Skeleton/><span className="sr-only">Loading files…</span></div>',
			errors: [{ messageId: "busy" }],
		},
		{
			code: '<CardContent aria-busy={true}><p role="status">{label}</p></CardContent>',
			errors: [{ messageId: "busy" }],
		},
		{
			code: '<div aria-busy><span className="sr-only">Checking passkeys…</span></div>',
			errors: [{ messageId: "busy" }],
		},
	],
});
