/** Ponto único de aplicação e os endpoints da API: sessão, estado do módulo, permissão, transacção, por esta ordem. */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"contratos", "licenciamento", "identidade"})
package mz.gestpro.api;
