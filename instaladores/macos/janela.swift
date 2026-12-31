// swift janela.swift <pid>: sai com 0 se o processo tiver uma janela normal à vista, com o tamanho da do GestPro.
// Só a posição e o dono da janela: ler o título pedia autorização para gravar o ecrã.
import CoreGraphics
import Foundation

let pid = Int(CommandLine.arguments[1])!
let janelas = CGWindowListCopyWindowInfo([.optionOnScreenOnly, .excludeDesktopElements], kCGNullWindowID) as? [[String: Any]] ?? []
let nossa = janelas.contains { janela in
    guard janela[kCGWindowOwnerPID as String] as? Int == pid, janela[kCGWindowLayer as String] as? Int == 0,
          let limites = janela[kCGWindowBounds as String] as? [String: Double] else { return false }
    return limites["Width"]! >= 900 && limites["Height"]! >= 500
}
exit(nossa ? 0 : 1)
