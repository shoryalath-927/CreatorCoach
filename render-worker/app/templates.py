"""Starter storyboards (the three example reels) with timed Hinglish voice lines.

Voice line text: Hindi words in Devanagari (TTS pronounces them right), tech words in English.
`caption` is the Roman-script version shown as on-screen captions.
A line's slot runs from scene start + offset until the next line or the end of its scene.
"""

CICD = {
    "id": "cicd",
    "title": "CI/CD in 45 seconds",
    "description": "Interview hook, factory-belt analogy, animated pipeline with LIVE deploy.",
    "storyboard": {
        "title": "CI/CD pipeline explained",
        "handle": "@yourhandle",
        "scenes": [
            {"type": "interview_hook", "duration": 6, "params": {
                "question": "CI/CD pipeline kya hota hai? 30 second mein samjhao.",
                "answer": "Code push karo, baaki sab automatic!"}},
            {"type": "concept_title", "duration": 5, "params": {
                "kicker": "CONCEPT", "title": "Pipeline = factory belt",
                "subtitle": "Har commit same steps se guzarta hai", "illustration": "belt",
                "belt": {"items": ["commit", "test", "build", "deploy"]}}},
            {"type": "pipeline_steps", "duration": 11.5, "params": {
                "title": "Ek commit ka safar", "artifact": "v2.1",
                "stations": [{"label": "Commit"}, {"label": "Test"}, {"label": "Build"}, {"label": "Scan"}],
                "steps": [
                    {"t": 1.0, "station": 0, "status": "running", "note": "Developer ne code push kiya"},
                    {"t": 1.8, "station": 0, "status": "pass"},
                    {"t": 2.4, "station": 1, "status": "running", "note": "Unit tests chal rahe hain"},
                    {"t": 4.0, "station": 1, "status": "pass"},
                    {"t": 4.6, "station": 2, "status": "running", "note": "Docker image ban rahi hai"},
                    {"t": 6.0, "station": 2, "status": "pass"},
                    {"t": 6.6, "station": 3, "status": "running", "note": "Security scan"},
                    {"t": 8.0, "station": 3, "status": "pass"}],
                "servers": 3, "deploy_at": 8.6}},
            {"type": "info_steps", "duration": 7, "params": {
                "kicker": "AGAR TEST FAIL HO?", "title": "Pipeline ruk jaati hai",
                "steps": [{"text": "Aage ke steps chalte hi nahi"},
                          {"text": "Developer ko turant alert milta hai"},
                          {"text": "Bug production tak nahi pahunchta"}]}},
            {"type": "save_cta", "duration": 3.5, "params": {
                "headline": "Save karo, interview mein kaam aayega", "sub": "CI/CD in 45 seconds",
                "hint": "Part 2: Canary release"}},
            {"type": "outro", "duration": 6, "params": {
                "points": ["CI = har commit pe auto test", "CD = pass hone pe auto deploy",
                           "Fail = pipeline wahi stop"],
                "next_text": "Canary release: pehle 10% users, phir sab"}},
        ],
    },
    "voice_lines": [
        {"scene": 0, "offset": 0.3, "text": "Interview में पूछा गया: CI/CD pipeline क्या होता है?",
         "caption": "Interview mein pucha gaya: CI/CD pipeline kya hota hai?"},
        {"scene": 1, "offset": 0.2, "text": "सोचो एक factory belt, जिस पर हर commit एक ही रास्ते से गुज़रता है।",
         "caption": "Socho ek factory belt, jis par har commit ek hi raaste se guzarta hai."},
        {"scene": 2, "offset": 0.8, "text": "पहले commit, फिर automatic tests, फिर build, और आख़िर में security scan।",
         "caption": "Pehle commit, phir automatic tests, phir build, aur aakhir mein security scan."},
        {"scene": 2, "offset": 8.4, "text": "सब pass? तो सीधा production पर live!",
         "caption": "Sab pass? Toh seedha production par live!"},
        {"scene": 3, "offset": 0.3, "text": "Test fail हुआ तो pipeline वहीं रुक जाती है, और bug production तक नहीं पहुँचता।",
         "caption": "Test fail hua toh pipeline wahin ruk jaati hai, aur bug production tak nahi pahunchta."},
        {"scene": 4, "offset": 0.2, "text": "इसे save कर लो, interview में काम आएगा।",
         "caption": "Ise save kar lo, interview mein kaam aayega."},
        {"scene": 5, "offset": 0.3, "text": "Next part में canary release समझेंगे। Follow करो!",
         "caption": "Next part mein canary release samjhenge. Follow karo!"},
    ],
}

CANARY = {
    "id": "canary",
    "title": "Canary release",
    "description": "Traffic shifting 0→100% on v2, plus an error and auto rollback.",
    "storyboard": {
        "title": "Canary release explained",
        "handle": "@yourhandle",
        "scenes": [
            {"type": "interview_hook", "duration": 6, "params": {
                "question": "Naya version sab users ko ek saath kyun nahi bhejte?",
                "answer": "Canary release! Pehle thode users, phir sab."}},
            {"type": "concept_title", "duration": 5, "params": {
                "kicker": "CONCEPT", "title": "Canary release",
                "subtitle": "Pehle chhota hissa, sab theek ho toh poora", "illustration": "split_bar",
                "split": {"left_label": "v1 stable", "right_label": "v2 canary", "left_pct": 90}}},
            {"type": "canary_split", "duration": 12, "params": {
                "title": "Rollout step by step",
                "timeline": [
                    {"t": 0, "share": 0, "note": "Saara traffic v1 par"},
                    {"t": 1.5, "share": 10, "note": "10% users ko v2"},
                    {"t": 4.0, "share": 30, "note": "Metrics theek hain, 30%"},
                    {"t": 6.5, "share": 60, "note": "Ab 60%"},
                    {"t": 9.0, "share": 100, "note": "Full rollout"}]}},
            {"type": "canary_split", "duration": 8.5, "params": {
                "kicker": "AGAR BUG HO?", "title": "Auto rollback",
                "timeline": [
                    {"t": 0, "share": 0},
                    {"t": 1.0, "share": 20, "note": "20% users pe v2"},
                    {"t": 3.5, "share": 20, "state": "error", "note": "Errors badh gaye!"},
                    {"t": 5.5, "share": 0, "state": "rollback", "note": "Sirf 20% users pe asar pada"}]}},
            {"type": "save_cta", "duration": 3.5, "params": {
                "headline": "Save karo, deploy se pehle yaad aayega", "hint": "Part 3: Auto scaling"}},
            {"type": "outro", "duration": 6, "params": {
                "points": ["Pehle chhota % traffic", "Metrics dekho, phir badhao", "Gadbad? Turant rollback"],
                "next_text": "Auto scaling: traffic 10x, phir bhi no crash"}},
        ],
    },
    "voice_lines": [
        {"scene": 0, "offset": 0.3, "text": "नया version सब users को एक साथ क्यों नहीं भेजते?",
         "caption": "Naya version sab users ko ek saath kyun nahi bhejte?"},
        {"scene": 1, "offset": 0.2, "text": "इसे कहते हैं canary release. पहले छोटा हिस्सा, फिर पूरा।",
         "caption": "Ise kehte hain canary release. Pehle chhota hissa, phir poora."},
        {"scene": 2, "offset": 1.2, "text": "पहले दस percent traffic v2 पर, metrics ठीक हैं तो तीस, फिर साठ।",
         "caption": "Pehle 10 percent traffic v2 par, metrics theek hain toh 30, phir 60."},
        {"scene": 2, "offset": 8.8, "text": "और फिर पूरा hundred percent!", "caption": "Aur phir poora 100 percent!"},
        {"scene": 3, "offset": 0.8, "text": "पर अगर errors बढ़ गए, तो automatic rollback, और सिर्फ़ बीस percent users पर असर।",
         "caption": "Par agar errors badh gaye, toh automatic rollback, aur sirf 20 percent users par asar."},
        {"scene": 4, "offset": 0.2, "text": "Save कर लो, deploy से पहले याद आएगा।",
         "caption": "Save kar lo, deploy se pehle yaad aayega."},
        {"scene": 5, "offset": 0.3, "text": "Next part में auto scaling. Follow करो!",
         "caption": "Next part mein auto scaling. Follow karo!"},
    ],
}

SCALING = {
    "id": "scaling",
    "title": "Auto scaling",
    "description": "Toll-booth analogy, CPU spike alarm, servers spawning and scaling back in.",
    "storyboard": {
        "title": "Auto scaling explained",
        "handle": "@yourhandle",
        "scenes": [
            {"type": "interview_hook", "duration": 6, "params": {
                "question": "Sale mein traffic 10x ho gaya, server crash kyun nahi hua?",
                "answer": "Auto scaling ne naye servers chala diye."}},
            {"type": "concept_title", "duration": 6, "params": {
                "kicker": "CONCEPT", "title": "Ek toll booth, 100 gaadiyan",
                "subtitle": "Counter badhao, jam khatam", "illustration": "toll_booth",
                "toll": {"label": "1 counter", "period": 1.6}}},
            {"type": "autoscaling", "duration": 13, "params": {
                "title": "Scaling live dekho", "max_servers": 6,
                "timeline": [
                    {"t": 0, "cpu": 35, "servers": 2, "note": "Normal traffic"},
                    {"t": 2.0, "cpu": 65, "servers": 2, "note": "Sale shuru!"},
                    {"t": 4.0, "cpu": 92, "servers": 2},
                    {"t": 5.6, "cpu": 70, "servers": 4, "note": "2 naye servers add"},
                    {"t": 7.6, "cpu": 50, "servers": 4, "note": "Load barabar bant gaya"},
                    {"t": 10.0, "cpu": 30, "servers": 2, "note": "Traffic kam, servers kam"}]}},
            {"type": "info_steps", "duration": 6.5, "params": {
                "kicker": "RULES", "title": "Scaling policy",
                "steps": [{"text": "CPU 80% se upar: +2 servers"},
                          {"text": "CPU 40% se neeche: servers kam karo"},
                          {"text": "Hamesha min 2, max 6 servers"}]}},
            {"type": "save_cta", "duration": 3.5, "params": {
                "headline": "Save karo, system design round mein poochenge", "hint": "Follow for more"}},
            {"type": "outro", "duration": 6, "params": {
                "points": ["Load badha: servers badhao", "Load ghata: paisa bachao", "Rules CPU pe based"],
                "next_text": "Load balancer andar se kaise kaam karta hai?"}},
        ],
    },
    "voice_lines": [
        {"scene": 0, "offset": 0.3, "text": "Sale में traffic दस गुना हो गया, फिर भी server crash क्यों नहीं हुआ?",
         "caption": "Sale mein traffic 10 guna ho gaya, phir bhi server crash kyun nahi hua?"},
        {"scene": 1, "offset": 0.2, "text": "सोचो एक toll booth पर सौ गाड़ियाँ। Counter बढ़ाओ, jam ख़त्म।",
         "caption": "Socho ek toll booth par 100 gaadiyan. Counter badhao, jam khatam."},
        {"scene": 2, "offset": 1.8, "text": "Sale शुरू, CPU ऊपर जा रहा है... eighty percent cross!",
         "caption": "Sale shuru, CPU upar ja raha hai... 80 percent cross!"},
        {"scene": 2, "offset": 5.6, "text": "Auto scaling ने दो नए servers जोड़ दिए, load बँट गया।",
         "caption": "Auto scaling ne do naye servers jod diye, load bant gaya."},
        {"scene": 2, "offset": 9.8, "text": "Traffic कम हुआ, तो servers भी कम। पैसा बचा।",
         "caption": "Traffic kam hua, toh servers bhi kam. Paisa bacha."},
        {"scene": 3, "offset": 0.3, "text": "ये सब rules CPU पर based होते हैं।", "caption": "Ye sab rules CPU par based hote hain."},
        {"scene": 4, "offset": 0.2, "text": "Save कर लो, system design round में पूछेंगे।",
         "caption": "Save kar lo, system design round mein poochenge."},
        {"scene": 5, "offset": 0.3, "text": "अगले part में load balancer. Follow करो!",
         "caption": "Agle part mein load balancer. Follow karo!"},
    ],
}

TEMPLATES = {t["id"]: t for t in (CICD, CANARY, SCALING)}
