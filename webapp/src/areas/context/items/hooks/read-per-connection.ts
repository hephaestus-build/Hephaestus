import { hashKey, type QueryKey } from "@tanstack/react-query";

/**
 * The hash of a read of work for the connections that the reader sees, their keys in one order.
 * When one leaves the workspace the work is read again, because a kept answer can hold its work.
 */
export function readPerConnection(connections: readonly string[]) {
	return (key: QueryKey) => hashKey([key, connections]);
}
