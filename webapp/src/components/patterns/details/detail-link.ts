import type { LinkOptions, RegisteredRouter } from "@tanstack/react-router";
import { createContext, useContext } from "react";

export type DetailOptions = LinkOptions<RegisteredRouter, string, string, string, string>;

/** `DetailBoundary` supplies the value. This module holds it, so a link does not load the drawer. */
export const DetailLink = createContext<(address: DetailOptions) => DetailOptions>(
	(address) => address,
);

/** Pass a typed linkOptions destination. Outside a workspace it stays a normal page link. */
export function useDetailLink() {
	return useContext(DetailLink);
}
