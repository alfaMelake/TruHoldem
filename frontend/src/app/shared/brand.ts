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
  /** The logo, on a transparent ground for the app's dark one, and how big the larger file is. */
  logo: {
    src: 'assets/brand/truholdem-logo-480.webp',
    src2x: 'assets/brand/truholdem-logo.webp',
    width: 1032,
    height: 224,
  },
} as const;

/** Builds a document title, e.g. `pageTitle('Poker Room')` -> "Poker Room · TruHoldem". */
export function pageTitle(page?: string): string {
  return page ? `${page} · ${BRAND.name}` : `${BRAND.name} — ${BRAND.tagline}`;
}
