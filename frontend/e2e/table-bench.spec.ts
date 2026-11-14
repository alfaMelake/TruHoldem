import { Page, expect, test } from '@playwright/test';

/**
 * The table canvas on the bench at /dev/table-bench: scripted hands played into the real
 * canvas, no backend needed -- only the dev server.
 *
 * Animated, each hand has to play to its end without an error on the page. Put straight
 * instead (animation off), where the table ends up is compared with a screenshot, so a
 * change that moves a card or a chip shows up in review. After an intended change to the
 * table's look, refresh them with `npx playwright test table-bench --update-snapshots`.
 */

const SCENARIOS = ['full-hand', 'runout-burst', 'split-pot', 'fold-around', 'back-to-back', 'big-pot'];

async function openBench(page: Page): Promise<string[]> {
  const errors: string[] = [];
  page.on('pageerror', err => errors.push(err.message));
  page.on('console', message => {
    if (message.type() === 'error') errors.push(message.text());
  });
  await page.goto('/dev/table-bench');
  // Headless browsers without a GPU may still fall back to HTML; either is a working table.
  await expect(page.getByTestId('bench-canvas-status')).not.toHaveText(/starting/);
  return errors;
}

async function play(page: Page, id: string): Promise<void> {
  await page.getByTestId(`bench-play-${id}`).click();
  await expect(page.getByTestId(`bench-done-${id}`)).toBeVisible({ timeout: 30_000 });
}

test.describe('table bench', () => {
  test.use({ viewport: { width: 1280, height: 800 } });

  test('draws the table on a canvas', async ({ page }) => {
    await openBench(page);
    await expect(page.getByTestId('bench-canvas-status')).toHaveText(/canvas live/);
    await expect(page.locator('app-table-canvas canvas')).toHaveCount(1);
  });

  for (const id of SCENARIOS) {
    test(`plays "${id}" through without an error`, async ({ page }) => {
      const errors = await openBench(page);
      await play(page, id);
      expect(errors).toEqual([]);
    });

    test(`puts "${id}" straight where it ends`, async ({ page }) => {
      await openBench(page);
      await expect(page.getByTestId('bench-canvas-status')).toHaveText(/canvas live/);
      await page.getByTestId('bench-animate').uncheck();
      await play(page, id);
      await expect(page.locator('.table-stage')).toHaveScreenshot(`${id}.png`, { maxDiffPixelRatio: 0.01 });
    });
  }

  test('reprints diamonds and clubs in the four-color deck', async ({ page }) => {
    await openBench(page);
    await expect(page.getByTestId('bench-canvas-status')).toHaveText(/canvas live/);
    await page.getByTestId('bench-animate').uncheck();
    await page.getByTestId('bench-four-color').check();
    await play(page, 'split-pot');
    await expect(page.locator('.table-stage')).toHaveScreenshot('split-pot-four-color.png', { maxDiffPixelRatio: 0.01 });
  });
});
