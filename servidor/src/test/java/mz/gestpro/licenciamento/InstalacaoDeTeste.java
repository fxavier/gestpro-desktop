package mz.gestpro.licenciamento;

import mz.gestpro.contratos.IdentidadeDaInstalacao;

record InstalacaoDeTeste(String id, byte[] chavePublica) implements IdentidadeDaInstalacao {}
