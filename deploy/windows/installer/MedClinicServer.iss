; MedClinic Server setup (Inno Setup 6.3+). Built by build.ps1:
;   ISCC.exe /DAppVersion=0.1.0 /DStage=<folder with server\ and pgsql\> MedClinicServer.iss
; The setup only copies files to {app}\staging and runs scripts\install.ps1, which does the real work (services,
; database, update with rollback). Running a newer setup.exe over an installed one updates it.

#ifndef AppVersion
  #error Pass /DAppVersion=x.y.z
#endif
#ifndef Stage
  #error Pass /DStage=<staging folder>
#endif

[Setup]
AppId={{6B1F2C2E-5D7A-4C8E-9B3E-2F6C1A9D7E41}
AppName=MedClinic Server
AppVersion={#AppVersion}
AppVerName=MedClinic Server {#AppVersion}
AppPublisher=MedClinic
VersionInfoVersion={#AppVersion}
DefaultDirName={autopf}\MedClinic
DisableDirPage=auto
DisableProgramGroupPage=yes
PrivilegesRequired=admin
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
; Windows 10 / Windows Server 2016 or newer.
MinVersion=10.0
OutputDir=out
OutputBaseFilename=MedClinicServer-Setup-{#AppVersion}
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern
ShowLanguageDialog=auto
CloseApplications=no
RestartApplications=no
SetupLogging=yes
UninstallDisplayName=MedClinic Server

[Languages]
Name: "ru"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
en.Configuring=Setting up the database and services. An update also copies the database first; this can take a few minutes...
ru.Configuring=Настройка базы данных и служб. При обновлении сначала копируется база данных; это может занять несколько минут...
en.Running=MedClinic Server is running.%n%nOn the clinic's computers open Chrome or Edge and go to:
ru.Running=MedClinic Server запущен.%n%nНа компьютерах клиники откройте Chrome или Edge по адресу:
en.NoAddress=(this computer has no network address yet)
ru.NoAddress=(у этого компьютера пока нет сетевого адреса)
en.Failed=MedClinic Server could not be set up.
ru.Failed=Не удалось установить MedClinic Server.
en.FailedShort=Setup did not finish. The reason and the log file are shown in the previous message; run setup again after fixing it.
ru.FailedShort=Установка не завершена. Причина и путь к журналу были показаны в предыдущем сообщении; исправьте и запустите установку ещё раз.
en.OpenNow=Open MedClinic in the browser
ru.OpenNow=Открыть MedClinic в браузере
en.DataKept=The programs were removed. The clinic's data (database, backups, settings) was kept in %1. Installing again will use it.
ru.DataKept=Программы удалены. Данные клиники (база данных, резервные копии, настройки) сохранены в %1. При повторной установке они будут использованы.

[Files]
Source: "{#Stage}\server\*"; DestDir: "{app}\staging\server"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "{#Stage}\pgsql\*"; DestDir: "{app}\staging\pgsql"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "scripts\common.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "scripts\install.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "scripts\tls.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "scripts\setup-lib.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "scripts\renew-certificate.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion
Source: "scripts\uninstall.ps1"; DestDir: "{app}\scripts"; Flags: ignoreversion

[Run]
Filename: "{code:LocalUrl}"; Description: "{cm:OpenNow}"; Flags: shellexec postinstall skipifsilent nowait; Check: InstallOk

[UninstallRun]
Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\scripts\uninstall.ps1"" -AppDir ""{app}"""; Flags: runhidden waituntilterminated; RunOnceId: "MedClinicUninstall"

[UninstallDelete]
Type: filesandordirs; Name: "{app}\server"
Type: filesandordirs; Name: "{app}\server.previous"
Type: filesandordirs; Name: "{app}\pgsql"
Type: filesandordirs; Name: "{app}\pgsql.previous"
Type: filesandordirs; Name: "{app}\staging"

[Code]
var
  InstallSucceeded: Boolean;
  Addresses: TArrayOfString;

function DataFile(Name: String): String;
begin
  Result := ExpandConstant('{commonappdata}\MedClinic\') + Name;
end;

procedure RunInstallScript;
var
  Code: Integer;
  Params, Reason: String;
  Lines: TArrayOfString;
  I: Integer;
begin
  WizardForm.StatusLabel.Caption := CustomMessage('Configuring');
  Params := '-NoProfile -ExecutionPolicy Bypass -File "' + ExpandConstant('{app}\scripts\install.ps1') + '"' +
    ' -AppDir "' + ExpandConstant('{app}') + '" -Version "{#AppVersion}"' +
    ' -Https "' + ExpandConstant('{param:HTTPS|auto}') + '"';
  InstallSucceeded := Exec(ExpandConstant('{sys}\WindowsPowerShell\v1.0\powershell.exe'), Params, '', SW_HIDE,
    ewWaitUntilTerminated, Code) and (Code = 0);
  if InstallSucceeded then
    LoadStringsFromFile(DataFile('address.txt'), Addresses)
  else begin
    Reason := '';
    if LoadStringsFromFile(DataFile('install-result.txt'), Lines) then
      for I := 0 to GetArrayLength(Lines) - 1 do Reason := Reason + #13#10 + Lines[I];
    Log('install.ps1 failed: ' + Reason);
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

function LocalUrl(Param: String): String;
begin
  if GetArrayLength(Addresses) > 0 then Result := Addresses[0] else Result := 'http://localhost';
end;

procedure CurPageChanged(CurPageID: Integer);
var
  Text: String;
  I: Integer;
begin
  if CurPageID <> wpFinished then Exit;
  if not InstallSucceeded then begin
    WizardForm.FinishedLabel.Caption := CustomMessage('FailedShort');
    Exit;
  end;
  Text := CustomMessage('Running') + #13#10;
  if GetArrayLength(Addresses) > 1 then
    for I := 1 to GetArrayLength(Addresses) - 1 do Text := Text + #13#10 + '      ' + Addresses[I]
  else
    Text := Text + #13#10 + '      ' + CustomMessage('NoAddress');
  WizardForm.FinishedLabel.Caption := Text;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if (CurUninstallStep = usPostUninstall) and not UninstallSilent then
    MsgBox(FmtMessage(CustomMessage('DataKept'), [ExpandConstant('{commonappdata}\MedClinic')]), mbInformation, MB_OK);
end;
