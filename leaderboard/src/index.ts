import { APPLE_APP_ATTEST_ROOT_PEM } from "./appattest";
import { createApp } from "./app";
import type { AppEnv } from "./env";

const app = createApp({
  now: () => Date.now(),
  appleRootsPem: [APPLE_APP_ATTEST_ROOT_PEM],
  fetch: (input, init) => fetch(input, init),
});

export default {
  fetch: app.fetch,
  scheduled: app.scheduled,
} satisfies ExportedHandler<AppEnv>;
