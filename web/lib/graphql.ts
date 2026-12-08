// P23 GraphQL mode (NEXT_PUBLIC_API_MODE=graphql): the demo calls the GraphQL BFF instead of REST.
// Contract: docs/contracts/graphql/rota.graphqls (served by the API under Spring profile "bff").
// Native fetch only, no GraphQL client library. The pure helpers (actionMutation, graphqlErrorMessage)
// are separate from fetch, like lib/api.ts.

import { ApiRequestError, apiBase, type DemoAction } from "./api";
import type { Roster } from "./types";

/** Every field the page renders; the same shape as the REST Roster (lib/types.ts). */
const ROSTER_FIELDS = `id fixture operation zone
  score { hard medium soft feasible }
  assignments { seatId start end skill employeeId }
  unassigned { seatId start end skill reasons }
  changes { seatId before after kind }
  pinnedSeatIds`;

export const SOLVE_MUTATION = "mutation Solve($fixture: String!) { solve(fixture: $fixture) { id } }";
export const REPAIR_MUTATION = "mutation Repair($fixture: String!) { repair(fixture: $fixture) { id } }";
export const ROSTER_QUERY = `query Roster($id: ID!) { roster(id: $id) { ${ROSTER_FIELDS} } }`;

export interface ActionMutation {
  field: "solve" | "repair";
  document: string;
  fixture: string;
}

/** The mutation behind a demo button (same fixtures as the REST actionPath). */
export function actionMutation(action: DemoAction): ActionMutation {
  switch (action) {
    case "solve-mini":
      return { field: "solve", document: SOLVE_MUTATION, fixture: "mini" };
    case "solve-tight":
      return { field: "solve", document: SOLVE_MUTATION, fixture: "tight" };
    case "repair-sick":
      return { field: "repair", document: REPAIR_MUTATION, fixture: "sick" };
  }
}

export interface GraphqlError {
  message: string;
  extensions?: { classification?: string };
}

interface GraphqlResponse<T> {
  data?: T | null;
  errors?: GraphqlError[];
}

/** Readable message for GraphQL errors: "<classification>: <message>" of the first error. */
export function graphqlErrorMessage(errors: GraphqlError[]): string {
  const first = errors[0];
  if (!first) {
    return "GraphQL error";
  }
  const classification = first.extensions?.classification;
  return classification ? `${classification}: ${first.message}` : first.message;
}

async function graphql<T>(document: string, variables: Record<string, string>, signal?: AbortSignal): Promise<T> {
  const endpoint = `${apiBase()}/graphql`;
  let response: Response;
  try {
    response = await fetch(endpoint, {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify({ query: document, variables }),
      signal,
    });
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === "AbortError") {
      throw cause;
    }
    throw new ApiRequestError(
      `Cannot reach the GraphQL BFF at ${endpoint}. Is the API running with Spring profile "bff"? ` +
        "If it is, check that it allows this page's origin (rota.web.origin).",
    );
  }
  let body: GraphqlResponse<T> | null = null;
  try {
    body = (await response.json()) as GraphqlResponse<T>;
  } catch {
    body = null;
  }
  if (body?.errors && body.errors.length > 0) {
    throw new ApiRequestError(graphqlErrorMessage(body.errors));
  }
  if (!response.ok) {
    throw new ApiRequestError(`HTTP ${response.status}`);
  }
  if (!body?.data) {
    throw new ApiRequestError(`HTTP ${response.status}: GraphQL response has no data`);
  }
  return body.data;
}

/**
 * Runs a demo action over GraphQL: the solve/repair mutation stores the roster and returns its id, then
 * the roster query reads it back (the same two steps as REST POST + GET). Throws ApiRequestError.
 */
export async function runGraphqlAction(action: DemoAction, signal?: AbortSignal): Promise<Roster> {
  const mutation = actionMutation(action);
  const created = await graphql<Partial<Record<"solve" | "repair", { id: string } | null>>>(
    mutation.document,
    { fixture: mutation.fixture },
    signal,
  );
  const id = created[mutation.field]?.id;
  if (!id) {
    throw new ApiRequestError(`${mutation.field} returned no roster`);
  }
  const read = await graphql<{ roster: Roster | null }>(ROSTER_QUERY, { id }, signal);
  if (!read.roster) {
    throw new ApiRequestError(`roster ${id} not found`);
  }
  return read.roster;
}
