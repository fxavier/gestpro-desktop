import subprocess,re
S='/private/tmp/claude-502/s/512890145197/scratchpad'; R=S+'/rev-exportacao2'; J=R+'/servidor/src/main/java/mz/gestpro/'; C=R+'/cliente/src-tauri'
def g(n,*ts):
    cmd="source %s/probe.env; %s/servidor/gradlew -p %s/servidor test --continue --rerun -i %s 2>&1"%(S,R,R,' '.join("--tests '%s'"%t for t in ts))
    o=subprocess.run(['bash','-c',cmd],capture_output=True,text=True).stdout
    print('=====',n); print('\n'.join(l for l in o.splitlines() if re.search(r'SONDA|FAILED|BUILD|error:|tests completed|AssertionError',l)),flush=True)
def mut(f,a,b):
    o=open(f).read(); assert o.count(a)>=1,a; open(f,'w').write(o.replace(a,b)); return lambda: open(f,'w').write(o)
g('base','*DocumentosDoMes*','*DescargaTest','*FicheirosNaPastaTest','*SondaParadosTest','*ExportacaoTest','*FicheiroIlegivelTest','*ExportacaoGrandeTest')
for i in range(3): g('corte %d'%i,'*ExportacaoTest.umaFalha*')
D=J+'faturacao/DocumentosDoMes.java'
u=[mut(D,'ISOLATION_REPEATABLE_READ','ISOLATION_READ_COMMITTED'),mut(D,'return d.tipo().equals(Especie.NOTA_CREDITO.name()) ? -1 : 1;','return 1;')]
g('M1 isolamento+efeito','*DocumentosDoMesTest','*ExportacaoTest')
for x in u[::-1]: x()
x=mut(D,'Descarga.enviarDepoisDeComposto(resposta, ficheiros, ','Descarga.enviar(resposta, '); g('M2 sem compor','*DocumentosDoMesParadosTest'); x()
