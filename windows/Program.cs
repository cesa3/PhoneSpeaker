using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Devices.Enumeration;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;
using System.Threading.Channels;
using System.Drawing;

namespace PhoneSpeaker;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new SpeakerForm());
    }
}

internal sealed class SpeakerForm : Form
{
    private static readonly Guid ServiceId = new("fd0a6b80-5b3e-45bd-a2c7-8cb856a5c1f0");
    private readonly ComboBox transport = new() { Dock = DockStyle.Fill, DropDownStyle = ComboBoxStyle.DropDownList };
    private readonly ComboBox devices = new() { Dock = DockStyle.Fill, DropDownStyle = ComboBoxStyle.DropDownList };
    private readonly ComboBox address = new() { Dock = DockStyle.Fill, DropDownStyle = ComboBoxStyle.DropDown };
    private readonly TextBox code = new() { Dock = DockStyle.Fill, PlaceholderText = "Six-digit pairing code", MaxLength = 6 };
    private readonly Button refresh = new() { Dock = DockStyle.Fill };
    private readonly Button connect = new() { Text = "Start streaming", Dock = DockStyle.Fill };
    private readonly Label status = new() { Dock = DockStyle.Fill };
    private readonly Label instruction = new() { Dock = DockStyle.Fill };
    private readonly System.Windows.Forms.Panel target = new() { Dock = DockStyle.Fill };
    private CancellationTokenSource? session;
    private readonly CancellationTokenSource lifetime = new();
    private bool closing;
    private bool isWifi => transport.SelectedIndex == 0;

    public SpeakerForm()
    {
        Text = "Phone Speaker";
        ClientSize = new Size(480, 440);
        MinimumSize = new Size(420, 470);
        BackColor = Color.FromArgb(245, 248, 252);
        Font = new Font("Segoe UI", 11);
        var layout = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(24), ColumnCount = 1, RowCount = 8 };
        foreach (int height in new[] { 56, 58, 38, 38, 38, 42, 48, 65 })
            layout.RowStyles.Add(new RowStyle(SizeType.Absolute, height));
        layout.Controls.Add(new Label { Text = "Phone Speaker", Font = new Font("Segoe UI", 25, FontStyle.Bold), ForeColor = Color.FromArgb(21, 41, 65), Dock = DockStyle.Fill });
        layout.Controls.Add(instruction);
        transport.Items.AddRange(["Wi-Fi", "Bluetooth"]);
        transport.SelectedIndex = 0;
        layout.Controls.Add(transport);
        target.Controls.Add(devices);
        target.Controls.Add(address);
        layout.Controls.Add(target);
        layout.Controls.Add(code);
        layout.Controls.Add(refresh);
        layout.Controls.Add(connect);
        layout.Controls.Add(status);
        Controls.Add(layout);
        transport.SelectedIndexChanged += async (_, _) => { ConfigureTransport(); await LoadDevices(); };
        refresh.Click += async (_, _) => await LoadDevices();
        connect.Click += async (_, _) => await ToggleStream();
        Shown += async (_, _) => { ConfigureTransport(); await LoadDevices(); };
        FormClosing += (_, _) => { closing = true; lifetime.Cancel(); session?.Cancel(); };
    }

    private void ConfigureTransport()
    {
        devices.Visible = !isWifi;
        address.Visible = code.Visible = isWifi;
        instruction.Text = isWifi
            ? "Connect both devices to the same Wi-Fi and start the Wi-Fi receiver on your phone."
            : "Pair your Android phone with Windows and start its Bluetooth receiver.";
        refresh.Text = isWifi ? "Find phones on Wi-Fi" : "Refresh paired devices";
        status.Text = isWifi ? "Choose a discovered phone or enter its IP address." : "Choose your paired phone.";
    }

    private async Task LoadDevices()
    {
        transport.Enabled = refresh.Enabled = connect.Enabled = false;
        try
        {
            if (isWifi)
            {
                string previous = address.Text;
                status.Text = "Searching the local network…";
                var found = await WifiTransport.DiscoverAsync(lifetime.Token);
                if (closing) return;
                address.Items.Clear();
                address.Items.AddRange(found.Cast<object>().ToArray());
                address.Text = !string.IsNullOrWhiteSpace(previous) ? previous : found.FirstOrDefault() ?? "";
                status.Text = found.Count == 0 ? "No phones found. Enter the IP shown on Android." : "Choose a phone and enter its pairing code.";
            }
            else
            {
                var paired = await DeviceInformation.FindAllAsync(BluetoothDevice.GetDeviceSelectorFromPairingState(true));
                if (closing) return;
                devices.DataSource = paired.Select(x => new DeviceChoice(x.Name, x.Id)).ToList();
                devices.DisplayMember = nameof(DeviceChoice.Name);
                status.Text = paired.Count == 0 ? "No paired Bluetooth devices found." : "Choose your phone and start streaming.";
            }
        }
        catch (Exception ex) { if (!closing) status.Text = ex.Message; }
        finally
        {
            if (!closing)
            {
                transport.Enabled = refresh.Enabled = true;
                connect.Enabled = isWifi || devices.Items.Count > 0;
            }
        }
    }

    private async Task ToggleStream()
    {
        if (session != null)
        {
            session.Cancel();
            connect.Enabled = false;
            return;
        }

        using var cancellation = new CancellationTokenSource();
        session = cancellation;
        var token = cancellation.Token;
        connect.Text = "Stop streaming";
        transport.Enabled = refresh.Enabled = devices.Enabled = address.Enabled = code.Enabled = false;
        try
        {
            if (isWifi)
            {
                status.Text = "Connecting to " + address.Text + "…";
                using var client = await WifiTransport.ConnectAsync(address.Text.Trim(), code.Text.Trim(), token);
                using var stream = client.GetStream();
                await StreamAudio((frame, ct) => stream.WriteAsync(frame, ct).AsTask(), token);
            }
            else if (devices.SelectedItem is DeviceChoice choice)
            {
                await StreamBluetooth(choice, token);
            }
        }
        catch (Exception) when (token.IsCancellationRequested)
        {
            if (!closing) status.Text = "Disconnected.";
        }
        catch (Exception ex)
        {
            if (!closing) status.Text = "Connection error: " + ex.Message;
        }
        finally
        {
            session = null;
            if (!closing)
            {
                connect.Text = "Start streaming";
                connect.Enabled = transport.Enabled = refresh.Enabled = devices.Enabled = address.Enabled = code.Enabled = true;
            }
        }
    }

    private async Task StreamBluetooth(DeviceChoice choice, CancellationToken token)
    {
        status.Text = "Connecting to " + choice.Name + "…";
        using var phone = await BluetoothDevice.FromIdAsync(choice.Id).AsTask(token);
        if (phone == null) throw new InvalidOperationException("Bluetooth device unavailable.");
        var services = await phone.GetRfcommServicesForIdAsync(RfcommServiceId.FromUuid(ServiceId), BluetoothCacheMode.Uncached).AsTask(token);
        if (services.Services.Count == 0) throw new InvalidOperationException("Start the receiver on your phone first.");
        using var service = services.Services[0];
        using var socket = new StreamSocket();
        using var registration = token.Register(socket.Dispose);
        await socket.ConnectAsync(service.ConnectionHostName, service.ConnectionServiceName, SocketProtectionLevel.BluetoothEncryptionAllowNullAuthentication).AsTask(token);
        using var writer = new DataWriter(socket.OutputStream);
        async Task Write(byte[] frame, CancellationToken ct)
        {
            writer.WriteBytes(frame);
            await writer.StoreAsync().AsTask(ct);
        }
        await Write([0x50, 0x53, 0x50, 0x31], token);
        await StreamAudio(Write, token);
    }

    private async Task StreamAudio(Func<byte[], CancellationToken, Task> write, CancellationToken token)
    {
        status.Text = "Streaming system audio · 24 kHz mono";
        using var audio = new AudioCapture();
        audio.Start();
        await foreach (byte[] frame in audio.Frames.ReadAllAsync(token))
            await write(frame, token);
        status.Text = "Audio capture stopped.";
    }

    private sealed record DeviceChoice(string Name, string Id);
}

internal sealed class AudioCapture : IDisposable
{
    private readonly WasapiLoopbackCapture capture = new();
    private readonly BufferedWaveProvider buffer;
    private readonly ISampleProvider resampler;
    private readonly Channel<byte[]> frames = Channel.CreateBounded<byte[]>(new BoundedChannelOptions(8)
    {
        FullMode = BoundedChannelFullMode.DropOldest,
        SingleReader = true,
        SingleWriter = true
    });
    private readonly float[] samples = new float[480];
    private readonly byte[] pending = new byte[960];
    private int pendingCount;

    public AudioCapture()
    {
        buffer = new BufferedWaveProvider(capture.WaveFormat)
        {
            BufferDuration = TimeSpan.FromSeconds(1),
            DiscardOnBufferOverflow = true,
            ReadFully = false
        };
        ISampleProvider mono = new MonoProvider(buffer.ToSampleProvider());
        resampler = new WdlResamplingSampleProvider(mono, 24000);
        capture.DataAvailable += OnData;
        capture.RecordingStopped += (_, e) => frames.Writer.TryComplete(e.Exception);
    }

    public ChannelReader<byte[]> Frames => frames.Reader;
    public void Start() => capture.StartRecording();

    private void OnData(object? sender, WaveInEventArgs e)
    {
        try
        {
            buffer.AddSamples(e.Buffer, 0, e.BytesRecorded);
            int count;
            while ((count = resampler.Read(samples, 0, samples.Length)) > 0)
            {
                for (int i = 0; i < count; i++)
                {
                    short pcm = (short)(Math.Clamp(samples[i], -1f, 1f) * short.MaxValue);
                    pending[pendingCount++] = (byte)pcm;
                    pending[pendingCount++] = (byte)(pcm >> 8);
                    if (pendingCount == pending.Length)
                    {
                        frames.Writer.TryWrite((byte[])pending.Clone());
                        pendingCount = 0;
                    }
                }
            }
        }
        catch (Exception ex) { frames.Writer.TryComplete(ex); }
    }

    public void Dispose()
    {
        capture.StopRecording();
        capture.Dispose();
        frames.Writer.TryComplete();
    }

    private sealed class MonoProvider(ISampleProvider source) : ISampleProvider
    {
        private float[] input = [];
        public WaveFormat WaveFormat { get; } = WaveFormat.CreateIeeeFloatWaveFormat(source.WaveFormat.SampleRate, 1);
        public int Read(float[] output, int offset, int count)
        {
            int channels = source.WaveFormat.Channels;
            int required = count * channels;
            if (input.Length < required) input = new float[required];
            int read = source.Read(input, 0, required) / channels;
            for (int frame = 0; frame < read; frame++)
            {
                float sum = 0;
                for (int channel = 0; channel < channels; channel++)
                    sum += input[frame * channels + channel];
                output[offset + frame] = sum / channels;
            }
            return read;
        }
    }
}
