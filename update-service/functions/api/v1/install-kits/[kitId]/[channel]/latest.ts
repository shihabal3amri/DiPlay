import {
  buildInstallKitResponse,
  type InstallKitEnv,
} from "../../../../../_shared/install-kits";
import { kvStorageEnv } from "../../../../../_shared/kv-storage";

const first = (value: string | string[] | undefined) =>
  Array.isArray(value) ? value[0] : value;

export const onRequestGet: PagesFunction<InstallKitEnv> = ({ env, params }) =>
  buildInstallKitResponse(kvStorageEnv(env), first(params.kitId), first(params.channel));
