# PooraGas – Round 2 pitch deck: speaker notes

## Slide 1 (cover)

Hello, I'm Aaryan from Team Axhhed. PooraGas tells a family how much cooking gas is left using only their phone and a spoon, so they can book at the right time. The phone on the right is the app's main screen design with sample values.

## Slide 2 (problem)

In 2026, during the West Asia supply crunch, the oil companies told people to book only when required. But a steel cylinder has no gauge, so nobody can tell when that is. Book late and you run out; book early and the 25-day rule blocks you. And short cylinders cost money.

## Slide 3 (users)

This is a problem for every one of India's 33 crore LPG homes: the cylinder has no gauge. Piped gas is only about 5% of LPG homes and is projected at about a fifth of kitchens even by 2070, so cylinders are here to stay. Villages, Ujjwala homes, which took only 4.71 cylinders each last year, and renters feel it most.

## Slide 4 (solution)

The user taps the cylinder five times with a spoon. The phone listens, finds the pitch of the ring, compares it with this cylinder's own full sound and the family's daily use, and tells them kilograms left, days left and when to book, out loud, in Hindi or English.

## Slide 5 (built)

This is not a concept. The app is built and installed on my phone. On my full cylinder it read 632.8 hertz and set it as 14.2 kilograms. The 30 days is the starting default until the app learns the home's usage. On my nearly empty spare it read 789.6 hertz. And the camera read the safety code on the collar. The demo video shows all of this live.

## Slide 6 (anyone)

A first-time user sees four simple cards with drawings, read aloud in Hindi or English: what you need, where to tap, how to tap and where to put the phone. A judge can pick it up and use it without any help.

## Slide 7 (research)

This isn't a guess. A University of Aveiro study measured an LPG cylinder's ring: 863 hertz full, 1058 empty. A Journal of Sensors paper detected near-empty cylinders the same way. Our Indian cylinder shows the same pattern with a spoon and a phone: a 25 percent rise, against their 23 percent. They needed lab equipment; we need a phone.

## Slide 8 (ourdata)

On our own cylinder, five taps on the same spot agree within 0.05 hertz. Full to nearly empty, the pitch rises about 25 percent. And we use the microphone because Android caps motion sensors near 200 hertz for apps, far below the ring.

## Slide 9 (doubts)

Here are the questions people usually ask. Yes, a phone can hear it: the mic is far faster than the ring, and taps repeat within 0.05 hertz. Yes, the physics is published. It is an estimate, and it shows how sure it is. Bad taps are thrown out. It calibrates on your own cylinder. And unlike sensors, it costs nothing.

## Slide 10 (prototype)

This runs today on my OnePlus Nord CE 4. Besides checking gas, it learns each home, reminds you to book, checks a new delivery, reads the safety date on the collar with the camera, and keeps a history you can share. The screen shown is the app's design with sample values; the demo video shows it live.

## Slide 11 (delivery)

When a new cylinder arrives, the family taps it at the door. If it rings higher than their past full cylinders, the app says to ask the delivery person to weigh it, which they are allowed to do. It also reads the safety test date on the collar. In the Bhopal case, Indian Oil said the gas went missing after the cylinders left the plant, which is why a check at the door matters. It is a warning, and the scale gives the final answer.

## Slide 12 (different)

Other gas-level products exist abroad, but they all need hardware: an ultrasound sensor, a smart scale or a special valve. Indian projects use load cells and Arduino. PooraGas needs nothing but the phone the family already owns.

## Slide 13 (phone)

Everything runs on the phone itself: the microphone, the accelerometer to reject bad taps, the vibration motor, the camera with offline text reading, and an offline voice. The app doesn't even ask for internet access, so it works in airplane mode and in villages with weak networks.

## Slide 14 (limits)

Here is what is proven, and what comes next. The pitch measurements are real. The kilogram accuracy so far comes from our simulation. So far we have recorded 18 taps on two real Indian cylinders, full and nearly empty, on one phone. The next step is a field test across many homes, cylinders and low-cost phones, starting in villages. And PooraGas helps families plan; it does not change the price of gas.

## Slide 15 (impact)

Families get it free. Distributors and oil companies benefit from fewer panic bookings and complaints. And it fits Ujjwala households who ration every cylinder. It costs almost nothing to run, because everything happens on the phone, so it can scale through the oil companies’ own booking apps, distributors, and Ujjwala and NGO pilots. Next, we test in villages, on low-cost phones and on many more cylinders.

## Slide 16 (close)

PooraGas: book your gas only when you need it. A phone and a spoon, offline, in Hindi, for the families who will stay on LPG. Thank you.
