/**
 * Brand identity, in one place.
 *
 * The product name is placeholder and expected to change, so nothing should
 * spell it literally. Route titles, the header wordmark and document titles all
 * read from here.
 */
export const BRAND = {
  /** Full product name, as shown in the header and document titles. */
  name: 'TruHoldem',
  /** Two-or-three letter mark for the header badge and tight spaces. */
  initials: 'TH',
  tagline: "Texas Hold'em Poker",
} as const;

/** Builds a document title, e.g. `pageTitle('Poker Room')` -> "Poker Room · TruHoldem". */
export function pageTitle(page?: string): string {
  return page ? `${page} · ${BRAND.name}` : `${BRAND.name} — ${BRAND.tagline}`;
}
