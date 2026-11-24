/** As much of a failed request as there is any telling from. */
export interface FailedRequest {
  status?: number;
  error?: unknown;
}

/** What to tell somebody about a request that failed: the server's own words, if it had any. */
export function describeHttpError(failure: FailedRequest | null | undefined): string {
  const said = (failure?.error as { message?: unknown } | null | undefined)?.message;
  // With no answer at all the body is the browser's own event, not the server's.
  if (failure?.status && typeof said === 'string' && said) return said;

  switch (failure?.status) {
    case 0:
      return 'The server could not be reached. Check your connection.';
    case 401:
      return 'You need to sign in.';
    case 403:
      return 'You do not have permission to do that.';
    case 404:
      return 'It could not be found. It may have been removed.';
    case 429:
      return 'Too many requests. Wait a moment and try again.';
    default:
      return 'Something went wrong. Please try again.';
  }
}
