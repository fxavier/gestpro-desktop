s=open('/fonte/src/recuperacao.test.tsx').read()
i=s.index("it.each([\n  ['o menu'"); j=s.index("const INTERROMPIDO")
bloco=s[i:j].replace("  ['o menu', (u: UserEvent) => u.click(screen.getByRole('link', { name: 'Início' }))],\n","").replace("])('com","])('REP %#%#com".replace("%#%#",""))
bloco=bloco.replace("  ['«Sair»', sair],","  ...Array.from({length: 400}, () => ['«Sair»', sair] as const),")
import re
bloco=bloco.replace("'REP com","'com")
k=s.index("it('troca com o código actual")
cab=s[:k]
ajud=s[s.index("const sair ="):i]
fim='''
import { appendFileSync } from 'node:fs';
import { afterEach as depois } from 'vitest';
depois(({ task }) => appendFileSync('/tmp/p/resultados', `${task.result?.state} ${Math.round(task.result?.duration ?? 0)}ms ${(task.result?.errors ?? []).map((e) => String(e.message).slice(0, 300).replaceAll('\\n', ' ')).join('|')} H1:${document.querySelector('main h1')?.textContent} CAMPOS:${[...document.querySelectorAll('input')].map((i) => `${i.name}=${i.value.length}`).join(',')} ALERTAS:${[...document.querySelectorAll('[role=alert]')].map((a) => a.textContent).join('/')}\\n`));
'''
open('/obra/cliente/src/rep.test.tsx','w').write(cab+ajud+bloco+fim)
