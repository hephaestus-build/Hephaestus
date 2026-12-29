/** The address, so that a person who followed a link can tell their own server from another one. */
export function SignInDestination({ host }: { host: string }) {
	return (
		<>
			You’re signing in to{" "}
			<strong className="font-medium wrap-anywhere text-foreground">{host}</strong>.
		</>
	);
}
