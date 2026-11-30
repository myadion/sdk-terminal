require "json"

package = JSON.parse(File.read(File.join(__dir__, "package.json")))

Pod::Spec.new do |s|
  s.name         = "myadion-terminal"
  s.version      = package["version"]
  s.summary      = "Adion Terminal : encaisser en présentiel (Tap to Pay) sur un compte Adion Pay."
  s.homepage     = "https://docs.myadion.com/api/tap-to-pay"
  s.license      = "MIT"
  s.authors      = { "Adion" => "help@myadion.com" }
  s.platforms    = { :ios => "15.1" }
  s.source       = { :git => "https://github.com/myadion/sdk-terminal.git", :tag => "v#{s.version}" }
  s.swift_version = "5.9"

  # Le pont React Native et le cœur iOS, copié dans ce paquet à la publication (scripts/sync-core.mjs).
  s.source_files = "ios/**/*.{h,m,swift}"

  s.dependency "React-Core"
  # Le moteur de paiement en présentiel, le seul certifié pour la plateforme d'Adion Pay.
  s.dependency "StripeTerminal", "5.8.0"
end
