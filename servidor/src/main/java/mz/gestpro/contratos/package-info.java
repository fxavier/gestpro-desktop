/**
 * O que dois ou mais módulos partilham, e as peças que diferem entre desktop e SaaS:
 *
 * <ul>
 *   <li>identidade: {@link mz.gestpro.contratos.Autenticacao};
 *   <li>direito aos módulos: {@link mz.gestpro.contratos.DireitoAosModulos};
 *   <li>ficheiros: {@link mz.gestpro.contratos.Ficheiros};
 *   <li>base de dados: {@link javax.sql.DataSource}, que já é essa interface. No SaaS, uma
 *       implementação que escolhe a base do cliente no início do pedido.
 * </ul>
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {})
package mz.gestpro.contratos;
