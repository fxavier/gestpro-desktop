#!/bin/bash
# Abre-se com dois cliques. Pede a palavra-passe de um administrador deste Mac.
echo 'Isto remove os programas do servidor GestPro deste Mac. Os dados ficam.'
read -r -p 'Escreva REMOVER para continuar: ' resposta
[ "$resposta" = REMOVER ] || { echo 'Nada foi alterado.'; exit 0; }
sudo "/Library/Application Support/GestPro Servidor/pacote/instalacao/gestpro-instalacao.sh" remover
