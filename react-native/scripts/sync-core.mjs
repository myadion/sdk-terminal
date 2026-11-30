// Copie le cœur Android et le cœur iOS dans le paquet React Native, avant la publication :
// le développeur n'installe qu'un paquet, @myadion/terminal.

import { cpSync, existsSync, mkdirSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, '..', '..');
const pkg = join(here, '..');

const copies = [
  [join(root, 'android', 'src', 'main', 'kotlin'), join(pkg, 'android', 'core', 'kotlin')],
  [join(root, 'ios', 'Sources', 'AdionTerminal'), join(pkg, 'ios', 'Core')],
];

for (const [from, to] of copies) {
  if (!existsSync(from)) {
    throw new Error(`Cœur introuvable : ${from}`);
  }
  rmSync(to, { recursive: true, force: true });
  mkdirSync(dirname(to), { recursive: true });
  cpSync(from, to, { recursive: true });
  console.log(`copié : ${to}`);
}
