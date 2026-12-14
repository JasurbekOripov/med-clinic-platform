; MedClinic Vendor Platform setup (Inno Setup 6.3+), without Docker. Built by build.ps1 -Product Vendor:
;   ISCC.exe /DAppVersion=0.1.0 /DStage=<folder with server\ and pgsql\> vendor\MedClinicVendor.iss
; The setup only copies files to {app}\staging and runs scripts\install-vendor.ps1, which does the real work (services,
; database, signing key, nightly backup, update with rollback). Running a newer setup over an installed one updates it.
; /KEYS=<folder> brings the license signing key of an earlier vendor server instead of creating a new one.

#ifndef AppVersion
  #error Pass /DAppVersion=x.y.z
#endif
#ifndef Stage
  #error Pass /DStage=<staging folder>
#endif

[Setup]
AppId={{33A8E59A-7025-460A-B780-78DE71A2A572}
AppName=MedClinic Vendor Platform
AppVersion={#AppVersion}
AppVerName=MedClinic Vendor Platform {#AppVersion}
AppPublisher=MedClinic
VersionInfoVersion={#AppVersion}
DefaultDirName={autopf}\MedClinicVendor
DisableDirPage=auto
DisableProgramGroupPage=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir=..\out
OutputBaseFilename=MedClinicVendor-Setup-{#AppVersion}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ShowLanguageDialog=auto
CloseApplications=no
RestartApplications=no
SetupLogging=yes
UninstallDisplayName=MedClinic Vendor Platform

[Languages]
Name: "ru"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
en.Configuring=Setting up the database, the license signing key and the services. An update also copies the database first; this can take a few minutes...
ru.Configuring=Настройка базы данных, ключа подписи лицензий и служб. При обновлении сначала копируется база данных; это может занять несколько минут...
en.Running=MedClinic Vendor Platform is running. Open it on this computer only:
ru.Running=MedClinic Vendor Platform запущена. Открывайте её только на этом компьютере:
en.FirstLogin=First sign-in (login and starting password):
ru.FirstLogin=Первый вход (логин и начальный пароль):
en.KeyCopy=Copy the folder %1 (license signing key) to a USB stick now and keep it away from this server. Without it no license can be issued or renewed.
ru.KeyCopy=Сейчас скопируйте папку %1 (ключ подписи лицензий) на флешку и храните её отдельно от сервера. Без неё нельзя выдавать и продлевать лицензии.
en.Failed=MedClinic Vendor Platform could not be set up.
ru.Failed=Не удалось установить MedClinic Vendor Platform.
en.FailedShort=Setup did not finish. The reason and the log file are shown in the previous message; run setup again after fixing it.
ru.FailedShort=Установка не завершена. Причина и путь к журналу были показаны в предыдущем сообщении; исправьте и запустите установку ещё раз.
en.OpenNow=Open the vendor console in the browser
ru.OpenNow=Открыть консоль вендора в браузере
en.DataKept=The programs were removed. The vendor data and the license signing key were kept in %1. Installing again will use them.
ru.DataKept=Программы удалены. Данные вендора и ключ подписи лицензий сохранены в %1. При повторной установке они будут использованы.

[Files]
Source: "{#Stage}\server\*"; DestDir: "{app}\staging\server"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "{#Stage}\pgsql\*"; DestDir: "{app}\staging\pgsql"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "..\scripts\common.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "..\scripts\setup-lib.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "install-vendor.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "backup-vendor.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "uninstall-vendor.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion

[Run]
Filename: "{code:ConsoleUrl}"; Description: "{cm:OpenNow}"; Flags: shellexec postinstall skipifsilent nowait; Check: InstallOk

[UninstallRun]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\scripts\uninstall-vendor.ps1"" -AppDir ""{app}"""; Flags: runhidden waituntilterminated; RunOnceId: "MedClinicVendorUninstall"

[UninstallDelete]
Type: filesandordirs; Name: "{app}\server"
Type: filesandordirs; Name: "{app}\server.previous"
Type: filesandordirs; Name: "{app}\pgsql"
Type: filesandordirs; Name: "{app}\pgsql.previous"
Type: filesandordirs; Name: "{app}\staging"

[Code]
var
  InstallSucceeded: Boolean;
  Url: String;

function DataFile(Name: String): String;
begin
  Result := ExpandConstant('{commonappdata}\MedClinicVendor\') + Name;
end;

procedure RunInstallScript;
var
  Code: Integer;
  Params, Reason, Keys: String;
  Lines: TArrayOfString;
  I: Integer;
begin
  WizardForm.StatusLabel.Caption := CustomMessage('Configuring');
  Params := '-NoProfile -ExecutionPolicy Bypass -File "' + ExpandConstant('{app}\scripts\install-vendor.ps1') + '"' +
    ' -AppDir "' + ExpandConstant('{app}') + '" -Version "{#AppVersion}"';
  Keys := ExpandConstant('{param:KEYS|}');
  if Keys <> '' then Params := Params + ' -KeyFolder "' + Keys + '"';
  InstallSucceeded := Exec(ExpandConstant('{sys}\WindowsPowerShell\v1.0\powershell.exe'), Params, '', SW_HIDE,
    ewWaitUntilTerminated, Code) and (Code = 0);
  if InstallSucceeded then begin
    if LoadStringsFromFile(DataFile('address.txt'), Lines) and (GetArrayLength(Lines) > 0) then Url := Trim(Lines[0]);
  end else begin
    Reason := '';
    if LoadStringsFromFile(DataFile('install-result.txt'), Lines) then
      for I := 0 to GetArrayLength(Lines) - 1 do Reason := Reason + #13#10 + Lines[I];
    Log('install-vendor.ps1 failed: ' + Reason);
    SuppressibleMsgBox(CustomMessage('Failed') + #13#10 + Reason, mbError, MB_OK, IDOK);
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssPostInstall then RunInstallScript;
end;

function InstallOk: Boolean;
begin
  Result := InstallSucceeded;
end;

function ConsoleUrl(Param: String): String;
begin
  if Url <> '' then Result := Url else Result := 'http://localhost:8080';
end;

procedure CurPageChanged(CurPageID: Integer);
var
  Text: String;
begin
  if CurPageID <> wpFinished then Exit;
  if not InstallSucceeded then begin
    WizardForm.FinishedLabel.Caption := CustomMessage('FailedShort');
    Exit;
  end;
  Text := CustomMessage('Running') + #13#10 + '      ' + ConsoleUrl('') + #13#10;
  if FileExists(DataFile('first-login.txt')) then
    Text := Text + #13#10 + CustomMessage('FirstLogin') + #13#10 + '      ' + DataFile('first-login.txt') + #13#10;
  Text := Text + #13#10 + FmtMessage(CustomMessage('KeyCopy'), [DataFile('keys')]);
  WizardForm.FinishedLabel.Caption := Text;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if (CurUninstallStep = usPostUninstall) and not UninstallSilent then
    MsgBox(FmtMessage(CustomMessage('DataKept'), [ExpandConstant('{commonappdata}\MedClinicVendor')]), mbInformation, MB_OK);
end;
