const express = require('express');
const fs = require('fs');
const path = require('path');
const cors = require('cors');
const multer = require('multer');
const bcrypt = require('bcrypt');
const jwt = require('jsonwebtoken');


const app = express();
const PORT = 4000;
const JWT_SECRET = 'bu_cok_gizli_bir_anahtar_olmalı_ve_kimse_bilmemeli_12345'; // Bu anahtarı değiştirin!

// --- Dosya Yolları ---
const DATA_PATH = path.join(__dirname, '..');
const DB_FILE_PATH = path.join(DATA_PATH, 'database.json');
const IMAGES_PATH = path.join(DATA_PATH, 'images');
const USERS_DB_PATH = path.join(DATA_PATH, 'users.json');
const usersFilePath = path.join(__dirname, 'users.json');

// --- Başlangıç Kontrolleri ---
// ... (Bu kısım önceki kodla aynı, o yüzden buraya eklemiyorum, sizde zaten var)

app.use(cors());
app.use(express.json());

// --- Güvenli Dosya Okuma Fonksiyonları ---
// --- Güvenli Dosya Okuma/Yazma Fonksiyonları ---
const readDatabase = (filePath) => {
    try {
        // Dosya yoksa hata vermemesi için kontrol ekleyelim
        if (!fs.existsSync(filePath)) {
            return []; 
        }
        const data = fs.readFileSync(filePath, 'utf8');
        // Dosya boşsa, parse hatası almamak için boş bir dizi döndür
        return data.trim() === '' ? [] : JSON.parse(data);
    } catch (error) {
        console.error(`${filePath} okunurken hata:`, error);
        return []; // Hata durumunda boş dizi döndür
    }
};

// Bu iki fonksiyonu da aynı hata kontrolü mantığıyla güncelleyelim
const readUsers = () => {
    // Zaten readDatabase fonksiyonumuz var, onu kullanalım! Daha temiz.
    return readDatabase(usersFilePath);
};

const writeUsers = (users) => {
    try {
        fs.writeFileSync(usersFilePath, JSON.stringify(users, null, 2));
    } catch (error) {
        console.error(`${usersFilePath} dosyasına yazılırken hata:`, error);
    }
};

// --- YENİ: LOGIN API ---
// --- YENİ: LOGIN API (HATA AYIKLAMA EKLENMİŞ HALİ) ---
app.post('/api/login', (req, res) => {
    const { username, password } = req.body;
    console.log(`\n--- Yeni Login Denemesi ---`);
    console.log(`Gelen Kullanıcı Adı: ${username}`);
    console.log(`Gelen Şifre: ${password}`);

    const users = readDatabase(USERS_DB_PATH);
    const user = users.find(u => u.username === username);

    if (!user) {
        console.log(`SONUÇ: Başarısız. '${username}' adında bir kullanıcı bulunamadı.`);
        return res.status(401).json({ message: 'Kullanıcı adı veya şifre hatalı' });
    }

    console.log(`Kullanıcı bulundu: ${user.username}. Rol: ${user.role}`);
    console.log(`Veritabanındaki Hash: ${user.passwordHash}`);

    bcrypt.compare(password, user.passwordHash, (err, isMatch) => {
        if (err) {
            console.error("bcrypt.compare sırasında HATA oluştu:", err);
            return res.status(500).json({ message: 'Sunucu hatası, lütfen tekrar deneyin.' });
        }

        if (isMatch) {
            console.log("SONUÇ: Başarılı. Şifre eşleşti!");
            const token = jwt.sign({ id: user.id, username: user.username, role: user.role }, JWT_SECRET, { expiresIn: '8h' });
            res.json({
                message: 'Giriş başarılı',
                token,
                user: { username: user.username, role: user.role }
            });
        } else {
            console.log("SONUÇ: Başarısız. Şifre EŞLEŞMEDİ!");
            return res.status(401).json({ message: 'Kullanıcı adı veya şifre hatalı' });
        }
    });
});

app.post('/api/register', (req, res) => {
    const { username, password } = req.body;

    // 1. Gelen veriyi kontrol et
    if (!username || !password) {
        return res.status(400).json({ message: 'Kullanıcı adı ve şifre alanları zorunludur.' });
    }

    const users = readUsers();

    // 2. Kullanıcı adı zaten var mı diye kontrol et
    if (users.find(user => user.username === username)) {
        return res.status(409).json({ message: 'Bu kullanıcı adı zaten alınmış.' });
    }

    // 3. Şifreyi hash'le
    bcrypt.hash(password, 10, (err, passwordHash) => {
        if (err) {
            console.error('Şifre hashlenirken hata:', err);
            return res.status(500).json({ message: 'Sunucuda bir hata oluştu.' });
        }

        // 4. Yeni kullanıcıyı oluştur
        const newUser = {
            id: users.length > 0 ? Math.max(...users.map(u => u.id)) + 1 : 1, // Otomatik yeni ID
            username,
            passwordHash,
            role: 'viewer' // Varsayılan olarak yeni kullanıcılar 'viewer' olsun
        };

        // 5. Yeni kullanıcıyı listeye ekle ve dosyaya yaz
        users.push(newUser);
        writeUsers(users);

        // 6. Başarılı yanıtı gönder
        res.status(201).json({ message: 'Kullanıcı başarıyla oluşturuldu! Şimdi giriş yapabilirsiniz.' });
    });
});

// --- YENİ: JWT Doğrulama Middleware ---
const authenticateToken = (req, res, next) => {
    const authHeader = req.headers['authorization'];
    const token = authHeader && authHeader.split(' ')[1]; // Bearer TOKEN

    if (token == null) return res.sendStatus(401); // Token yoksa

    jwt.verify(token, JWT_SECRET, (err, user) => {
        if (err) return res.sendStatus(403); // Token geçersizse
        req.user = user; // Kullanıcı bilgisini isteğe ekle
        next(); // Bir sonraki adıma geç
    });
};

// --- Multer Ayarları (Değişiklik yok) ---
const storage = multer.diskStorage({ destination: IMAGES_PATH, /* ... */ });
const upload = multer({ storage: storage });

// --- Ponpon API Rotaları (Artık Korumalı) ---

app.get('/api/pompoms', authenticateToken, (req, res) => {
    const pompoms = readDatabase(DB_FILE_PATH);
    res.json(pompoms);
});

app.get('/images/:imageName', authenticateToken, (req, res) => {
    // ... (Kod aynı)
});

// Sadece Admin'lerin erişebileceği rotalar
const isAdmin = (req, res, next) => {
    if (req.user.role !== 'admin') {
        return res.status(403).send('Bu işlem için yetkiniz yok.');
    }
    next();
};

app.post('/api/pompoms', authenticateToken, isAdmin, upload.single('ponponFoto'), (req, res) => {
    // ... (Ponpon ekleme kodu aynı)
});

app.delete('/api/pompoms/:id', authenticateToken, isAdmin, (req, res) => {
    // ... (Ponpon silme kodu aynı)
});


app.listen(PORT, () => {
    console.log(`SURYA Ponpon Arşivi sunucusu http://localhost:${PORT} adresinde çalışıyor.`);
});