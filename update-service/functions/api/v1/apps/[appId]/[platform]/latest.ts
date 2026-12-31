import type { Env } from "../../../../../_shared/latest";
import { latestManifestResponse } from "../../../../../_shared/latest";
import { kvStorageEnv } from "../../../../../_shared/kv-storage";

// A client that does not name a channel is served the test channel.
export const onRequestGet: PagesFunction<Env> = async ({ request, env, params }) =>
  latestManifestResponse(request, kvStorageEnv(env), params.appId, params.platform, undefined);
