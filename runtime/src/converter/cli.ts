// Load the frozen inputs inside the error boundary. Driver and compiler errors can contain private text.
try {
	const { run } = await import("./operator.ts");
	const result = await run(process.argv.slice(2));
	process.stdout.write(`${JSON.stringify(result)}\n`);
} catch {
	console.error(
		"Workflow conversion stopped. Check the release, database access and migration lock. Inspect again before retrying.",
	);
	process.exitCode = 1;
}
