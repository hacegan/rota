import { expect, test, type Page } from "@playwright/test";

// P23 test 4: the calendar demo in GraphQL mode against the real BFF (/graphql, profile bff) and solver.
// Same expected outcomes as the REST tests (tests/demo.spec.ts): mini 14 seats all assigned, hard 0;
// sick repair one change S06#0 E2 -> E3. Every API call must be a POST to /graphql; none may hit REST.

function watchApiCalls(page: Page): { graphql: string[]; rest: string[] } {
  const calls = { graphql: [] as string[], rest: [] as string[] };
  page.on("request", (request) => {
    const url = request.url();
    if (url.endsWith("/graphql") && request.method() === "POST") {
      calls.graphql.push(url);
    } else if (url.includes("/api/rosters")) {
      calls.rest.push(url);
    }
  });
  return calls;
}

async function runScenario(page: Page, label: string): Promise<{ graphql: string[]; rest: string[] }> {
  const calls = watchApiCalls(page);
  await page.goto("/");
  await expect(page.locator("header")).toContainText("/graphql (GraphQL BFF)");
  await page.getByRole("button", { name: label, exact: true }).click();
  await expect(page.locator("table.week")).toBeVisible();
  await expect(page.locator(".error")).toHaveCount(0);
  return calls;
}

test("graphql mode: solve mini renders 14 assigned cells and a feasible score", async ({ page }) => {
  const calls = await runScenario(page, "Solve mini");

  await expect(page.locator("table.week .entry-assigned")).toHaveCount(14);
  await expect(page.locator("table.week .entry-empty")).toHaveCount(0);
  const score = page.getByRole("region", { name: "Score" });
  await expect(score).toContainText("Feasible: no hard rule broken.");
  await expect(score.locator("dd").first()).toHaveText("0");

  // mutation solve + query roster
  expect(calls.graphql.length).toBeGreaterThanOrEqual(2);
  expect(calls.rest).toEqual([]);
});

test("graphql mode: sick repair highlights the change S06#0 E2 -> E3", async ({ page }) => {
  const calls = await runScenario(page, "Sick repair");

  await expect(page.locator("table.week td.cell.changed")).toHaveCount(2);
  await expect(page.locator("table.week .entry-changed")).toContainText("S06#0");
  await expect(page.locator("table.week .entry-changed")).toContainText("was E2");
  const changes = page.getByRole("region", { name: "Changes" });
  await expect(changes.getByRole("heading")).toHaveText("Changes (1)");
  await expect(changes.getByRole("listitem")).toHaveText(["S06#0: E2 → E3 (reassigned)"]);

  // mutation repair + query roster
  expect(calls.graphql.length).toBeGreaterThanOrEqual(2);
  expect(calls.rest).toEqual([]);
});
