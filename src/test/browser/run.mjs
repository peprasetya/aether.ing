// node run.mjs [part of a test's name]
import { readdirSync } from 'node:fs';
import { runAll } from './lib.mjs';
const only = process.env.ONLY;
for (const f of readdirSync(new URL(".", import.meta.url)).sort()) if (f.endsWith(".test.mjs") && (!only || f.startsWith(only))) await import("./" + f);
process.exit(await runAll(process.argv[2]) ? 1 : 0);
