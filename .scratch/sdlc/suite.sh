#!/bin/bash
# uso: suite.sh <pasta servidor> [args gradle]; resume o resultado
S=/private/tmp/claude-502/s/512890145197/scratchpad; . $S/env.sh; cd "$1"; shift
l=$S/suite-$$.log
$S/pistas/pesado.sh ./gradlew test --console=plain "$@" >$l 2>&1; e=$?
grep -E "FAILED$|BUILD|error:|warning:" $l | head -20
python3 - <<'E'
import glob,xml.etree.ElementTree as T
t=f=s=0
for x in glob.glob('build/test-results/test/*.xml'):
    r=T.parse(x).getroot(); t+=int(r.get('tests')); s+=int(r.get('skipped')); f+=int(r.get('failures'))+int(r.get('errors'))
    for c in r.iter('testcase'):
        for z in list(c.findall('failure')):
            q=[l for l in z.text.splitlines() if l.startswith('Caused by')]
            print(c.get('classname'),c.get('name'),z.text[:200],(q or [''])[-1][:300])
print(t,'testes',f,'falhas',s,'saltados')
E
exit $e
