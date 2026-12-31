import type { Env } from "../../../../../../_shared/latest";
import { latestManifestResponse } from "../../../../../../_shared/latest";
import { kvStorageEnv } from "../../../../../../_shared/kv-storage";

export const onRequestGet: PagesFunction<Env> = ({ request, env, params }) =>
  latestManifestResponse(request, kvStorageEnv(env), params.appId, params.platform, params.channel);
