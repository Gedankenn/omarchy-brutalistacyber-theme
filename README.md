# Brutalistacyber 1.0.0

Tema industrial cyberdeck para o OmaLauncher (OWL 33). Quatro páginas em português, grade 6×10, fonte JetBrains Mono e paleta escura com acento vermelho sinal, ciano fósforo e verde lima:

1. **01 OPS** — Relógio, clima atual, radar de chuva 24h e previsão de 5 dias (wttr.in e Open-Meteo), agenda de 14 dias, avisos, cronômetro Deep Work (Pomodoro) e passos/energia.
2. **02 IA·ENG** — Telemetria local de tokens (Codex, Gemini/Antigravity, OpenCode e Grok), cotas ativas (Codex e Gemini), heatmap de contribuições do GitHub (`gh`), latência ICMP/API, atualizações do `pacman`, USD/BRL e BTC/USD.
3. **03 SYS·NET** — Osciloscópios de potência da bateria (mW/mA), rede RX/TX em tempo real, RAM, disco, SoC, top processos Linux e sensores físicos (Bluetooth, bússola, luz ambiente).
4. **04 DECK** — Apps frequentes, painel completo de tempo de uso com relógio radial 24h e histórico de 14 dias, console de áudio com espectro visual, atalhos de shell (bash/btop/tmux/files) e chaves rápidas de hardware.

A consulta de cotas do Codex segue [glasshaus](https://github.com/SimonSchubert/omarchy-widgets/tree/main/faces/hermes-os/glasshaus) de hermes-os (MIT).

## Instalação

Extraia o ZIP e abra a pasta `brutalistacyber` no Linux do launcher. Instale os pacotes necessários pelo `pacman` se ainda não tiver (`python`, `curl`, `iputils`, `iproute2`, `procps-ng`, `tmux`, `btop` e opcionalmente `github-cli`). Execute:

```bash
bash instalar.sh
```

O instalador guarda os arquivos anteriores em uma pasta de backup (`~/brutalistacyber-backup.*`) antes de aplicar estilo, layout, tema, widgets e scripts auxiliares.

## Privacidade e integrações opcionais

- Agenda, avisos, apps, mídia, bateria, rede e sensores são lidos localmente no aparelho.
- Clima consulta `wttr.in` e `Open-Meteo` (enviando coordenadas aproximadas se você conceder localização).
- O painel **IA·ENG** lê registros locais de uso de Codex, Antigravity e OpenCode, executa `agy usage --json`, usa sua sessão local do Codex para consultar cotas em `chatgpt.com`, usa o `gh` autenticado para o heatmap do GitHub e consulta `api.github.com/zen`, `open.er-api.com` e `api.coinbase.com`. Sem esses agentes ou logins, os campos opcionais simplesmente ficam em branco. Nenhuma credencial é incluída.
- A pasta `brutalist-usage-app/` contém o código-fonte opcional de um app Android auxiliar (`UsageStatsManager`) que expõe o tempo exato de tela em `127.0.0.1:18765` para a tela de Tempo de Uso do DECK. Sem ele, o DECK funciona normalmente com o rastreador nativo do launcher.

[Baixar pacote completo](https://github.com/Gedankenn/omarchy-brutalistacyber-theme/releases/latest/download/brutalistacyber-completo.zip)
