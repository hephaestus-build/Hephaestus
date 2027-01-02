/**
 * The key of the cached reads of one API operation, for a test of a page that joins several modules.
 * It names the operation, as the runtime does when it reads a workspace again, so the test does not
 * call a request that belongs to another module. As a filter it also finds keys with more in them.
 */
export function cachedReadKey(operation: string, path: Record<string, string>) {
	return [{ _id: operation, path }] as const;
}
