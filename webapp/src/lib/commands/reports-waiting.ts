/** Says how much product feedback waits for an instance admin, after the name of its entry. */
export function reportsWaiting(count: number): string {
	return `${count} ${count === 1 ? "report" : "reports"} waiting`;
}
