param([switch]$Check)
$ErrorActionPreference='Stop'
function Invoke-BalancePhone([ValidateSet('status','approve','release')]$Action,[ValidateSet('wife','husband')]$Role,[string]$Code='') {
    if ($Action -eq 'approve' -and $Code -notmatch '^[0-9]{8}$') {return 'expired'}
    $lines=Get-Content "$HOME/Desktop/Доступ к VPS.txt" -Encoding UTF8
    $address=$lines[0].Trim()
    if ($address -notmatch '^[0-9.]+$' -or $lines[1].Trim() -ne 'root'){throw 'address'}
    $env:SSH_ASKPASS_REQUIRE='force'
    $env:SSH_ASKPASS="$PSScriptRoot\AskBalance.cmd"
    $env:DISPLAY=':0'
    $response="$Action $Role $Code" | & "$env:SystemRoot\System32\OpenSSH\ssh.exe" -T -o StrictHostKeyChecking=yes -o NumberOfPasswordPrompts=1 -o ConnectTimeout=10 "root@$address" 'cd /opt/balance-https && python3 -c ''import devices,sys; print(devices.control(*sys.stdin.readline().split()))''' 2>&1
    if($LASTEXITCODE -or "$response" -notmatch '^(free|paired|released|approved|expired|occupied)$'){throw 'ssh'}
    return "$response"
}
if($Check){return}
Add-Type -AssemblyName PresentationFramework
[xml]$layout=@"
<Window xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation" Title="Баланс · Телефоны" Width="470" SizeToContent="Height" WindowStartupLocation="CenterScreen" ResizeMode="NoResize" FontSize="16" Background="#F4F7FB">
<StackPanel Margin="26">
<TextBlock Text="Доступ к семейной книге" FontWeight="SemiBold" FontSize="23" Margin="0,0,0,16"/>
<ComboBox Name="Role" Padding="8" SelectedIndex="0"><ComboBoxItem>Жена</ComboBoxItem><ComboBoxItem>Муж</ComboBoxItem></ComboBox>
<TextBlock Name="Info" TextWrapping="Wrap" Margin="0,12" Foreground="#155760"/>
<TextBlock TextWrapping="Wrap" Text="Нажмите свою роль на телефоне. Введите сюда код с его экрана в течение 10 минут."/>
<TextBox Name="Code" MaxLength="8" Padding="8" FontSize="22" Margin="0,12"/>
<Button Name="Approve" Content="Подтвердить телефон" Padding="8" Background="#145B56" Foreground="White"/>
<Button Name="Release" Content="Отвязать телефон" Padding="8" Margin="0,10" Foreground="#9C2626"/>
<Button Name="Refresh" Content="Обновить статус" Padding="6"/>
</StackPanel></Window>
"@
$window=[Windows.Markup.XamlReader]::Load([Xml.XmlNodeReader]::new($layout))
foreach($id in 'Role','Info','Code','Approve','Release','Refresh'){Set-Variable -Name "ui$id" -Value $window.FindName($id)}
function Update-BalancePhone($action) {
    $role=@('wife','husband')[$uiRole.SelectedIndex]
    $label=$uiRole.SelectedItem.Content
    if($action -eq 'release' -and [Windows.MessageBox]::Show("Отвязать телефон «$label»? Доступ к серверу прекратится. Книга сохранится. Локальные данные останутся на устройстве.",'Баланс','YesNo','Warning','No') -ne 'Yes'){return}
    $uiRelease.IsEnabled=$uiApprove.IsEnabled=$false
    try {
        $result=Invoke-BalancePhone $action $role $uiCode.Text.Trim()
        $uiCode.Clear()
        $uiInfo.Text=@{free='Роль свободна.';paired='Телефон привязан.';approved="Готово. Снова нажмите «$label» на телефоне.";released='Телефон отвязан. Роль свободна.';expired='Проверьте роль и код. Если прошло 10 минут, запросите новый код.';occupied='Роль занята.'}[$result]
        $uiRelease.IsEnabled=$result -in 'paired','approved','occupied'
        $uiApprove.IsEnabled=!$uiRelease.IsEnabled
    } catch {$uiInfo.Text='Не удалось проверить сервер. Проверьте сеть и файл доступа. При предупреждении SSH о смене ключа остановитесь.'}
}
$uiRole.Add_SelectionChanged({$uiCode.Clear();Update-BalancePhone status})
$uiRefresh.Add_Click({Update-BalancePhone status})
$uiApprove.Add_Click({Update-BalancePhone approve})
$uiRelease.Add_Click({Update-BalancePhone release})
$window.Add_ContentRendered({Update-BalancePhone status})
$null=$window.ShowDialog()
