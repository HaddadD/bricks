import { createApp } from "./app";
import type { AppEnv } from "./env";

const app = createApp({
  now: () => Date.now(),
  fetch: (input, init) => fetch(input, init),
});

export default {
  fetch: app.fetch,
  scheduled: app.scheduled,
} satisfies ExportedHandler<AppEnv>;
