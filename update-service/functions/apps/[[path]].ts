import { kvAssetResponse } from "../_shared/kv-assets";

interface AssetEnv {
  META: KVNamespace;
}

export const onRequestGet: PagesFunction<AssetEnv> = ({ request, env, params }) =>
  kvAssetResponse(env.META, params.path, request.method);

export const onRequestHead: PagesFunction<AssetEnv> = ({ request, env, params }) =>
  kvAssetResponse(env.META, params.path, request.method);
