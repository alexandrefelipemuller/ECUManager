# Gravação de firmware via USB (Desktop)

Baseado na análise do SpeedyLoader (`../SpeedyLoader`, v1.7.0).

## Como o SpeedyLoader funciona

Wrapper Electron sobre 3 binários embarcados (`bin/<tool>-<os>-<arch>`):

| Placa | Detecção | Ferramenta | Arquivo |
|---|---|---|---|
| ATmega2560 | serial VID `2341` PID `0010`/`0042`; CH340 `1a86`; porta desconhecida → assume Mega | `avrdude -patmega2560 -cwiring -b115200 -P <porta> -D -U flash:w:<hex>:i` | `.hex` |
| Teensy 3.5/3.6/4.1 | VID `16C0`, versão por `bcdDevice` (0x276/0x277/0x280); também em modo HID | `teensy_post_compile -board= -reboot ...` (1 retry) | `.hex` |
| STM32F407 | só DFU: `0483`, `bcdDevice 0x2200` (serial `0483:5740` é bloqueado) | `dfu-util -d vid:pid -a 0 -s 0x08000000:leave -D <bin>` | `.bin` |

Endpoints:
- versões: `https://speeduino.com/fw/versions` (texto, uma por linha)
- firmware: `speeduino.com/fw/bin/<v>.hex`, `fw/teensy35|36|41/<v>-teensy3x.hex`, `fw/stm32f407/<v>-stm32f407.bin`
- INI: `https://speeduino.com/fw/<v>.ini`
- release notes: `api.github.com/repos/noisymime/speeduino/releases/tags/<v>`
- base tunes: `github.com/speeduino/Tunes/raw/main/index.json`

## Decisão

- **AVR (Mega2560): STK500v2 em Kotlin nativo** sobre jSerialComm — sem binários, funciona em todos os SO/arch (inclusive Pi arm64), progresso exato.
- **STM32 (DFU): `dfu-util` embarcado** em `appResources` (libusb/WinUSB inevitável).
- **Teensy: `teensy_loader_cli` embarcado** (HID proprietário).
- avrdude/dfu-util são GPL → embarcar exige cumprir a GPL (mais um motivo para AVR nativo).

## Arquitetura

`ecu-core` (`core-protocol`, pacote `io.ecucore.firmware`):
- `IntelHexParser` — `.hex` → imagem binária (checksum, registros 02/04).
- `FirmwareBoard` + `FirmwareBoardDetector` — família por VID/PID/bcd.
- `SpeeduinoFirmwareCatalog` — lista de versões, URLs de firmware/INI/notas por placa.
- `Stk500v2` — frames/checksum/comandos, puro e testável.
- `FirmwareImageValidator` — imagem compatível com a placa (tamanho/endereço).

`desktopApp` (`desktopMain`):
- `FirmwareFlasher` (`flash(image, port, onProgress)`) com `Stk500v2SerialFlasher`, `DfuUtilFlasher`, `TeensyCliFlasher`.
- `ExternalToolLocator` (binário por `os.name`/`os.arch` em `compose.application.resources.dir`).
- `feature/firmware/FirmwareFlashScreen.kt` + `FirmwareNavigation`/`FirmwareRouteHost`; strings em `Localization.kt`.

## Fluxo (wizard)

1. Versão (online + release notes) ou arquivo local.
2. Placa (auto por VID/PID, editável; aviso STM32 em modo serial).
3. Pré-gravação: oferecer ponto de restauração do tune; desconectar a ECU; baixar firmware + INI para o cache.
4. Gravação: progresso escrita → verificação, log expansível.
5. Pós: reconectar (INI pela nova assinatura), oferecer base tune / restore point.

## Riscos

- Reset por DTR varia (CH340 vs 16u2) → retry de `SIGN_ON` logo após o reset.
- Imagem incompatível com a placa → validar antes.
- Linux: grupo `dialout`, regras udev para DFU/Teensy. Windows: Zadig/WinUSB para DFU. macOS: assinar binários embarcados.
- Testes sem hardware: fixtures HEX/STK500v2 e um dispositivo STK500v2 fake.

## Fases

1. [x] ecu-core: parser HEX, catálogo, detecção de placa, protocolo STK500v2 (com testes).
2. [x] `Stk500v2Programmer` (ecu-core) + `JSerialCommFirmwarePort` + tela Ferramentas → Atualizar firmware (só Mega2560). Falta validar em hardware real.
3. [x] Ponto de restauração antes de gravar, INI oficial da versão (fallback quando o catálogo não tem a assinatura exata) e reconexão automática.
3.5. [x] Melhorias do Mega: card visual de sucesso/falha, versão atual da ECU, notas da versão, base tunes da Speeduino (github.com/speeduino/Tunes, aplicados pelo importador de .msq).
3.6. [x] Variantes de firmware (`FirmwareVariants` no ecu-core): Speeduino oficial, Slowduino e Speeduino- (releases do GitHub, asset escolhido por padrão de nome por placa). O Speeduino- precisa publicar os .hex como assets da release.
4. [ ] STM32 via dfu-util.
5. [ ] Teensy via teensy_loader_cli.
