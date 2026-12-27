const entryControl =
	"w-full min-w-0 field-surface px-2.5 text-base transition-colors outline-none placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:bg-input/50 disabled:opacity-50 aria-invalid:border-destructive md:text-sm dark:disabled:bg-input/80";

/** The active segment has its own fill. A browser selection must not cover the digits. */
const segmentedEntry =
	"field-surface flex h-9 w-full min-w-0 cursor-text items-center rtl:justify-end px-2.5 text-base tabular-nums transition-colors focus-within:border-ring focus-within:ring-2 focus-within:ring-focus-halo aria-invalid:border-destructive data-disabled:pointer-events-none data-disabled:bg-input/50 data-disabled:opacity-50 data-[invalid]:border-destructive md:text-sm dark:data-disabled:bg-input/80 entry-segments";

export { entryControl, segmentedEntry };
