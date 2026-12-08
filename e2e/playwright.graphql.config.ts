import { defineConfig, devices } from "@playwright/test";
import * as path from "node:path";

// P23 GraphQL project (ADR 0010): the same demo, built with NEXT_PUBLIC_API_MODE=graphql, against the API
// started with Spring profile "bff" (GraphQL BFF on /graphql). Separate from playwright.config.ts so the
// REST tests (tests/demo.spec.ts) and their servers stay exactly as they are.
//   API: the bootstrap jar (scripts/build.ps1 first; verify_p23.ps1 does that), profile bff, port 8091,
//        rota.web.origin = this web origin (CORS for /graphql)
//   Web: next build + next start in web/ on port 3010 (not 3000/3001: REST E2E and Grafana use those)
// Run: npx playwright test -c playwright.graphql.config.ts   (npm run test:graphql)
// With CI set (verify_p23.ps1 sets it) Playwright starts its own servers and fails if a port is taken.
// Note: next build writes web/.next, which the REST run rebuilds before it starts (QUESTIONS.md P23 A8).

const repoRoot = path.resolve(__dirname, "..");
const apiBase = "http://localhost:8091";
const webBase = "http://localhost:3010";
const reuse = !process.env.CI;

const javaHome = process.env.JAVA_HOME;
if (!javaHome) {
  throw new Error("JAVA_HOME missing; run scripts/env.ps1 first");
}
const javaExe = path.join(javaHome, "bin", process.platform === "win32" ? "java.exe" : "java");

export default defineConfig({
  testDir: "./tests-graphql",
  // One shared API and a CPU-heavy solver: run tests one after another.
  fullyParallel: false,
  workers: 1,
  retries: 0,
  timeout: 120_000,
  expect: { timeout: 60_000 },
  reporter: [["list"]],
  outputDir: "test-results/graphql",
  use: {
    baseURL: webBase,
    viewport: { width: 1440, height: 900 },
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  projects: [{ name: "graphql", use: { ...devices["Desktop Chrome"], viewport: { width: 1440, height: 900 } } }],
  webServer: [
    {
      command:
        `"${javaExe}" -jar bootstrap/target/rota-bootstrap-0.1.0-SNAPSHOT.jar --server.port=8091 ` +
        `--rota.fixtures-dir=fixtures --spring.profiles.active=bff --rota.web.origin=${webBase}`,
      cwd: repoRoot,
      url: `${apiBase}/api/health`,
      timeout: 180_000,
      reuseExistingServer: reuse,
      stdout: "ignore",
      stderr: "pipe",
    },
    {
      command: "npm run build && npm run start -- --port 3010",
      cwd: path.join(repoRoot, "web"),
      url: webBase,
      timeout: 300_000,
      reuseExistingServer: reuse,
      env: { NEXT_PUBLIC_API_BASE: apiBase, NEXT_PUBLIC_API_MODE: "graphql" },
      stdout: "ignore",
      stderr: "pipe",
    },
  ],
});
